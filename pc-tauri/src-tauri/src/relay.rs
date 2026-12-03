//! 中继通道：连中继服务器、TLS 握手（证书指纹 TOFU）、设备码配对。
//!
//! 中继服务器的文本协议（与 Java `RelayClient` 一致）：
//! ```text
//! 客户端 → FYR1 <role> <device> <pin> <name>\n      role = ctrl | host
//! 服务端 → OK\n            （host：登记成功，等待配对）
//! 服务端 → PAIRED\n        （ctrl：配对成功）
//! 服务端 → ERR <code> <msg>\n
//! ```
//! 配对完成后同一条连接直接跑二进制帧协议。

use crate::link::{explain, read_line, Inbound, Out};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{channel, Receiver, Sender};
use std::sync::Arc;
use std::time::Duration;

pub struct Opened {
    pub inbound: Inbound,
    pub out: Out,
    pub fingerprint: Option<String>,
    pub tls: bool,
}

/// 连接中继并完成设备码配对，返回可直接跑帧协议的连接。
pub fn open(
    host: &str,
    port: u16,
    tls: bool,
    role: &str,
    device: &str,
    pin: &str,
    name: &str,
) -> Result<Opened, String> {
    let addr: SocketAddr = {
        let mut it = (host, port)
            .to_socket_addrs()
            .map_err(|e| format!("地址解析失败: {e}"))?;
        it.next().ok_or_else(|| "地址解析为空".to_string())?
    };
    let tcp = TcpStream::connect_timeout(&addr, Duration::from_secs(10))
        .map_err(|e| format!("连不上中继 {host}:{port}（{e}）"))?;
    let _ = tcp.set_nodelay(true);

    if !tls {
        let mut tcp = tcp;
        pair_plain(&mut tcp, role, device, pin, name)?;
        let _ = tcp.set_read_timeout(None);
        let writer = tcp.try_clone().map_err(|e| e.to_string())?;
        return Ok(Opened {
            inbound: Inbound::tcp(tcp),
            out: Out::Tcp(writer),
            fingerprint: None,
            tls: false,
        });
    }

    // TLS：只允许 1.2（与服务端保持一致），证书只取指纹不校验链（TOFU）
    let connector = native_tls::TlsConnector::builder()
        .danger_accept_invalid_certs(true)
        .min_protocol_version(Some(native_tls::Protocol::Tlsv12))
        .max_protocol_version(Some(native_tls::Protocol::Tlsv12))
        .build()
        .map_err(|e| format!("TLS 初始化失败: {e}"))?;
    let tls_stream = connector
        .connect(host, tcp)
        .map_err(|e| format!("TLS 连接失败: {e}"))?;
    let fingerprint = match tls_stream.peer_certificate() {
        Ok(Some(cert)) => Some(sha256_hex(&cert.to_der().unwrap_or_default())),
        _ => None,
    };
    let mut tls_stream = tls_stream;
    pair_tls(&mut tls_stream, role, device, pin, name)?;

    // 交给泵线程：此后读写都走队列，避免 TLS 流不可分割的问题
    let (in_tx, in_rx): (Sender<Vec<u8>>, Receiver<Vec<u8>>) = channel();
    let (out_tx, out_rx): (Sender<Vec<u8>>, Receiver<Vec<u8>>) = channel();
    let alive = Arc::new(AtomicBool::new(true));
    spawn_pump(tls_stream, in_tx, out_rx, alive.clone());

    Ok(Opened {
        inbound: Inbound::queue(in_rx),
        out: Out::Queue(out_tx),
        fingerprint,
        tls: true,
    })
}

fn pair_plain(
    s: &mut TcpStream,
    role: &str,
    device: &str,
    pin: &str,
    name: &str,
) -> Result<(), String> {
    s.set_read_timeout(Some(Duration::from_secs(25)))
        .map_err(|e| e.to_string())?;
    do_pair(s, role, device, pin, name)
}

fn pair_tls(
    s: &mut native_tls::TlsStream<TcpStream>,
    role: &str,
    device: &str,
    pin: &str,
    name: &str,
) -> Result<(), String> {
    s.get_ref()
        .set_read_timeout(Some(Duration::from_secs(25)))
        .map_err(|e| e.to_string())?;
    do_pair(s, role, device, pin, name)
}

/// 文本行配对：发 FYR1，读 OK / PAIRED / ERR。要求同一个流既能读也能写。
fn do_pair<T: Read + Write>(
    s: &mut T,
    role: &str,
    device: &str,
    pin: &str,
    name: &str,
) -> Result<(), String> {
    let safe_name: String = if name.trim().is_empty() {
        "device".to_string()
    } else {
        name.trim().replace(' ', "_")
    };
    let hello = format!("FYR1 {} {} {} {}\n", role, device, pin, safe_name);
    s.write_all(hello.as_bytes())
        .and_then(|_| s.flush())
        .map_err(|e| format!("发送配对请求失败: {e}"))?;

    let mut line = read_line(s, 600)
        .map_err(|e| format!("读取中继响应失败: {e}"))?
        .ok_or_else(|| "中继没有响应就断开了".to_string())?
        .trim()
        .to_string();
    if line.starts_with("ERR") {
        return Err(format!("中继拒绝: {}", explain(&line)));
    }
    if line == "OK" {
        if role == "ctrl" {
            line = read_line(s, 600)
                .map_err(|e| format!("读取配对结果失败: {e}"))?
                .ok_or_else(|| "中继断开".to_string())?
                .trim()
                .to_string();
        } else {
            // host：登记成功，等控制端接入（由控制端触发 PAIRED）
            return Ok(());
        }
    }
    if !line.starts_with("PAIRED") {
        return Err(format!("中继返回了意外响应: {line}"));
    }
    Ok(())
}

fn sha256_hex(data: &[u8]) -> String {
    let mut h = Sha256::new();
    h.update(data);
    h.finalize()
        .iter()
        .map(|b| format!("{b:02X}"))
        .collect::<Vec<_>>()
        .join(":")
}

/// 判断某个读错误是「暂时没有数据」还是「连接坏了」。
///
/// native-tls 在 Windows 上走 schannel，`SO_RCVTIMEO` 到期时并不一定回
/// `WouldBlock`：实测会给出 `Other` + 原始错误码 10060（WSAETIMEDOUT）。
/// 这类错误必须继续轮询，否则中继一配对就断（现象是 `failed to fill whole buffer`）。
fn is_timeout_err(e: &std::io::Error) -> bool {
    use std::io::ErrorKind::*;
    if matches!(e.kind(), WouldBlock | TimedOut | Interrupted) {
        return true;
    }
    matches!(
        e.raw_os_error(),
        Some(10060) | Some(10035) | Some(995) | Some(11) | Some(110)
    )
}

fn pump_log(msg: &str) {
    use std::io::Write as _;
    let path = std::env::temp_dir().join("vanta-relay-pump.log");
    if let Ok(mut f) = std::fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(path)
    {
        let _ = writeln!(f, "[{}] {msg}", crate::api::now_ms());
    }
}

/// TLS 泵：独占 TlsStream，双向转发。
fn spawn_pump(
    mut tls: native_tls::TlsStream<TcpStream>,
    in_tx: Sender<Vec<u8>>,
    out_rx: Receiver<Vec<u8>>,
    alive: Arc<AtomicBool>,
) {
    let _ = tls
        .get_ref()
        .set_read_timeout(Some(Duration::from_millis(120)));
    std::thread::spawn(move || {
        let mut buf = vec![0u8; 64 * 1024];
        while alive.load(Ordering::Relaxed) {
            // 出站
            while let Ok(chunk) = out_rx.try_recv() {
                if let Err(e) = tls.write_all(&chunk) {
                    pump_log(&format!(
                        "写失败 kind={:?} raw={:?} {e}",
                        e.kind(),
                        e.raw_os_error()
                    ));
                    alive.store(false, Ordering::Relaxed);
                    break;
                }
            }
            if !alive.load(Ordering::Relaxed) {
                break;
            }
            let _ = tls.flush();
            // 入站
            match tls.read(&mut buf) {
                Ok(0) => {
                    pump_log("对端关闭（读到 0 字节）");
                    break;
                }
                Ok(n) => {
                    if in_tx.send(buf[..n].to_vec()).is_err() {
                        break;
                    }
                }
                Err(ref e) if is_timeout_err(e) => {}
                Err(e) => {
                    pump_log(&format!(
                        "读失败 kind={:?} raw={:?} {e}",
                        e.kind(),
                        e.raw_os_error()
                    ));
                    break;
                }
            }
        }
        alive.store(false, Ordering::Relaxed);
    });
}
