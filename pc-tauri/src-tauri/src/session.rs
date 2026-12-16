//! 一条被控端连接：局域网直连或公网中继 → 握手 → 读循环 → 心跳 → 输入下发。
//!
//! 画面优先走 ffmpeg（H.264/H.265 → JPEG），找不到 ffmpeg 就退回被控端的 JPEG 直传模式。

use crate::ffmpeg::{find_ffmpeg, Decoder};
use crate::link::{Inbound, Out};
use crate::proto::{self, Reader, Writer};
use crate::relay;
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tauri::{AppHandle, Emitter};

#[derive(Clone, serde::Serialize)]
struct StatsEvent {
    fps: i32,
    kbps: i32,
}

#[derive(Clone, serde::Serialize)]
struct LogEvent {
    msg: String,
}

pub struct Session {
    out: Option<Arc<Out>>,
    connected: Arc<AtomicBool>,
    decoder: Arc<Mutex<Decoder>>,
    latest: Arc<Mutex<Vec<u8>>>,
    seq: Arc<AtomicU64>,
    dims: Arc<Mutex<(i32, i32)>>,
    use_ffmpeg: bool,
    ffmpeg_path: Option<String>,
    remote_w: i32,
    remote_h: i32,
    codec: String,
    fingerprint: Option<String>,
    pull: Arc<Mutex<Option<std::fs::File>>>,
    /// 最近一次 ping 发出时刻（毫秒）
    ping_at: Arc<AtomicU64>,
    /// 最近一次 pong 往返（毫秒），0 表示还没测到
    rtt_ms: Arc<AtomicU64>,
    /// 被控端上报的 fps / kbps
    fps: Arc<AtomicU64>,
    kbps: Arc<AtomicU64>,
    /// 传输进度：总字节 / 已完成字节
    up_total: Arc<AtomicU64>,
    up_done: Arc<AtomicU64>,
    down_total: Arc<AtomicU64>,
    down_done: Arc<AtomicU64>,
    /// 当前传输的文件名（上传/下载各一个）
    up_name: Arc<Mutex<String>>,
    down_name: Arc<Mutex<String>>,
    privacy: Arc<AtomicBool>,
}

impl Session {
    pub fn new() -> Self {
        let path = find_ffmpeg();
        let label = path
            .as_ref()
            .map(|p| p.display().to_string())
            .unwrap_or_default();
        let decoder = Decoder::new(path.unwrap_or_else(|| "ffmpeg".into()));
        Self {
            out: None,
            connected: Arc::new(AtomicBool::new(false)),
            decoder: Arc::new(Mutex::new(decoder)),
            latest: Arc::new(Mutex::new(Vec::new())),
            seq: Arc::new(AtomicU64::new(0)),
            dims: Arc::new(Mutex::new((1600, 900))),
            use_ffmpeg: false,
            ffmpeg_path: if label.is_empty() { None } else { Some(label) },
            remote_w: 1600,
            remote_h: 900,
            codec: "h264".into(),
            fingerprint: None,
            pull: Arc::new(Mutex::new(None)),
            ping_at: Arc::new(AtomicU64::new(0)),
            rtt_ms: Arc::new(AtomicU64::new(0)),
            fps: Arc::new(AtomicU64::new(0)),
            kbps: Arc::new(AtomicU64::new(0)),
            up_total: Arc::new(AtomicU64::new(0)),
            up_done: Arc::new(AtomicU64::new(0)),
            down_total: Arc::new(AtomicU64::new(0)),
            down_done: Arc::new(AtomicU64::new(0)),
            up_name: Arc::new(Mutex::new(String::new())),
            down_name: Arc::new(Mutex::new(String::new())),
            privacy: Arc::new(AtomicBool::new(false)),
        }
    }

    pub fn is_connected(&self) -> bool {
        self.connected.load(Ordering::Relaxed)
    }

    pub fn frame_seq(&self) -> u64 {
        self.seq.load(Ordering::Relaxed)
    }

    pub fn frame_bytes(&self) -> Vec<u8> {
        self.latest.lock().map(|g| g.clone()).unwrap_or_default()
    }

    /// 单次 IPC 同时拿序号和帧：返回空 = 没有新帧，否则 `[seq:u64 LE][jpeg]`。
    /// 前端每帧只需一次 invoke，省掉 frame_seq + frame_data 的往返。
    pub fn frame_poll(&self, since: u64) -> Vec<u8> {
        let seq = self.seq.load(Ordering::Relaxed);
        if seq == since {
            return Vec::new();
        }
        if let Ok(g) = self.latest.lock() {
            if g.is_empty() {
                return Vec::new();
            }
            let mut out = Vec::with_capacity(8 + g.len());
            out.extend_from_slice(&seq.to_le_bytes());
            out.extend_from_slice(&g);
            return out;
        }
        Vec::new()
    }

    pub fn frame_dims(&self) -> (i32, i32) {
        self.dims.lock().map(|d| *d).unwrap_or((1600, 900))
    }

    pub fn rtt_ms(&self) -> u64 {
        self.rtt_ms.load(Ordering::Relaxed)
    }

    pub fn net_stats(&self) -> serde_json::Value {
        serde_json::json!({
            "rttMs": self.rtt_ms.load(Ordering::Relaxed),
            "fps": self.fps.load(Ordering::Relaxed),
            "kbps": self.kbps.load(Ordering::Relaxed),
            "connected": self.is_connected(),
        })
    }

    pub fn transfer_status(&self) -> serde_json::Value {
        let up_name = self.up_name.lock().map(|g| g.clone()).unwrap_or_default();
        let down_name = self.down_name.lock().map(|g| g.clone()).unwrap_or_default();
        serde_json::json!({
            "up": {
                "name": up_name,
                "total": self.up_total.load(Ordering::Relaxed),
                "done": self.up_done.load(Ordering::Relaxed),
            },
            "down": {
                "name": down_name,
                "total": self.down_total.load(Ordering::Relaxed),
                "done": self.down_done.load(Ordering::Relaxed),
            },
        })
    }

    pub fn privacy(&self) -> bool {
        self.privacy.load(Ordering::Relaxed)
    }

    /// 让被控端物理屏幕黑屏（亮度置 0），画面仍然继续采集传输
    pub fn set_privacy(&self, on: bool) -> Result<(), String> {
        self.write(proto::T_PRIVACY, &[if on { 1 } else { 0 }])?;
        self.privacy.store(on, Ordering::Relaxed);
        Ok(())
    }

    pub fn ffmpeg_path(&self) -> Option<String> {
        self.ffmpeg_path.clone()
    }

    pub fn fingerprint(&self) -> Option<String> {
        self.fingerprint.clone()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn connect(
        &mut self,
        app: AppHandle,
        host: String,
        port: u16,
        pin: String,
        relay_mode: bool,
        device_code: String,
        tls: bool,
    ) -> Result<(), String> {
        if self.is_connected() {
            self.disconnect("重新连接".into());
        }

        let (inbound, out, fingerprint) = if relay_mode {
            if device_code.trim().is_empty() {
                return Err("中继模式要填设备码".into());
            }
            log(
                &app,
                &format!(
                    "连接中继 {host}:{port}{} · 设备码 {device_code}",
                    if tls { "（TLS 1.2）" } else { "（明文）" }
                ),
            );
            let opened = relay::open(
                &host,
                port,
                tls,
                "ctrl",
                device_code.trim(),
                &pin,
                "vanta-pc-tauri",
            )?;
            if let Some(fp) = &opened.fingerprint {
                log(&app, &format!("中继证书指纹 {}", fp));
            }
            log(&app, "中继配对成功");
            (opened.inbound, Arc::new(opened.out), opened.fingerprint)
        } else {
            let addr: SocketAddr = {
                let mut it = (host.as_str(), port)
                    .to_socket_addrs()
                    .map_err(|e| format!("地址解析失败: {e}"))?;
                it.next().ok_or_else(|| "地址解析为空".to_string())?
            };
            log(&app, &format!("连接 {addr}（局域网）"));
            let stream = TcpStream::connect_timeout(&addr, Duration::from_secs(8))
                .map_err(|e| format!("连接失败: {e}"))?;
            let _ = stream.set_nodelay(true);
            let writer = stream.try_clone().map_err(|e| e.to_string())?;
            (Inbound::tcp(stream), Arc::new(Out::Tcp(writer)), None)
        };
        self.fingerprint = fingerprint;

        let hello = Writer::new()
            .i32(proto::VERSION)
            .utf("VANTA PC (Tauri)")
            .utf(&pin)
            .done();
        out.frame(proto::T_HELLO, &hello)
            .map_err(|e| format!("发送握手失败: {e}"))?;

        let mut inbound = inbound;
        inbound.set_timeout(Some(Duration::from_secs(12)));
        let frame = proto::read_frame(&mut inbound).map_err(|e| format!("握手失败: {e}"))?;
        if frame.kind != proto::T_HELLO_RESP {
            return Err(format!("握手响应异常: 0x{:02X}", frame.kind));
        }
        let mut r = Reader::new(&frame.data);
        let st = r.i32();
        let dev = r.utf();
        let _session = r.i32();
        let w = r.i32();
        let h = r.i32();
        let msg = r.utf();
        if st != proto::ST_OK {
            return Err(format!("{} {}", proto::status_name(st), msg));
        }
        inbound.set_timeout(None);

        self.remote_w = if w > 0 { w } else { 1600 };
        self.remote_h = if h > 0 { h } else { 900 };
        self.connected.store(true, Ordering::Relaxed);

        self.use_ffmpeg = self.ffmpeg_path.is_some();
        if self.use_ffmpeg {
            let cache = self.latest.clone();
            let seq = self.seq.clone();
            let mut d = self.decoder.lock().unwrap();
            d.set_size(self.remote_w, self.remote_h);
            let ok = d.start("h264", move |jpeg| {
                if let Ok(mut g) = cache.lock() {
                    *g = jpeg;
                    seq.fetch_add(1, Ordering::Relaxed);
                }
            });
            drop(d);
            if ok {
                self.codec = "h264".into();
                log(&app, "画面模式：H.264/H.265 → ffmpeg 解码");
            } else {
                self.use_ffmpeg = false;
                log(&app, "ffmpeg 启动失败，回退 JPEG 直传");
            }
        } else {
            log(&app, "没找到 ffmpeg（可放到程序目录或 PATH），使用 JPEG 直传");
        }
        let fmt = if self.use_ffmpeg { 0 } else { 2 };
        out.frame(proto::T_VIDEO_FMT, &Writer::new().i32(fmt).done())
            .map_err(|e| e.to_string())?;

        let _ = app.emit(
            "vanta:connected",
            serde_json::json!({
                "device": dev, "width": self.remote_w, "height": self.remote_h,
                "mode": if self.use_ffmpeg { "ffmpeg" } else { "jpeg" },
                "relay": relay_mode
            }),
        );
        log(&app, &format!("已连接 {dev}（{w}x{h}）"));

        self.out = Some(out.clone());
        self.spawn_reader(app.clone(), inbound, out.clone());
        self.spawn_keepalive(out);
        Ok(())
    }

    fn spawn_reader(&self, app: AppHandle, mut inbound: Inbound, out: Arc<Out>) {
        let connected = self.connected.clone();
        let decoder = self.decoder.clone();
        let cache = self.latest.clone();
        let seq = self.seq.clone();
        let dims = self.dims.clone();
        let pull = self.pull.clone();
        let ping_at = self.ping_at.clone();
        let rtt = self.rtt_ms.clone();
        let stats_fps = self.fps.clone();
        let stats_kbps = self.kbps.clone();
        let down_total = self.down_total.clone();
        let down_done = self.down_done.clone();
        let down_name = self.down_name.clone();
        let use_ffmpeg = self.use_ffmpeg;
        let mut codec = self.codec.clone();
        let mut dbg_n: u64 = 0;
        let debug = std::env::var("VANTA_DEBUG").is_ok();
        std::thread::spawn(move || loop {
            if !connected.load(Ordering::Relaxed) {
                break;
            }
            match proto::read_frame(&mut inbound) {
                Ok(frame) => match frame.kind {
                    proto::T_JPEG_FRAME => {
                        let mut r = Reader::new(&frame.data);
                        let w = r.i32();
                        let h = r.i32();
                        let _ts = r.i64();
                        let jpeg = r.bytes();
                        if let Ok(mut d) = dims.lock() {
                            if w > 0 && h > 0 {
                                *d = (w, h);
                            }
                        }
                        if let Ok(mut g) = cache.lock() {
                            *g = jpeg;
                            seq.fetch_add(1, Ordering::Relaxed);
                        }
                    }
                    proto::T_VIDEO_CONFIG => {
                        let mut r = Reader::new(&frame.data);
                        let codec_id = r.i32();
                        let vw = r.i32();
                        let vh = r.i32();
                        let _ = r.i32();
                        let csd0 = r.bytes();
                        let csd1 = r.bytes();
                        let want = if codec_id == proto::CODEC_HEVC { "hevc" } else { "h264" };
                        if debug {
                            eprintln!(
                                "[dbg] T_VIDEO_CONFIG codec={} {}x{} csd0={} csd1={}",
                                want, vw, vh, csd0.len(), csd1.len()
                            );
                        }
                        if let Ok(mut d) = dims.lock() {
                            if vw > 0 && vh > 0 {
                                *d = (vw, vh);
                            }
                        }
                        if use_ffmpeg {
                            let mut d = decoder.lock().unwrap();
                            d.set_size(vw, vh);
                            if want != codec || !d.is_running() {
                                let cache2 = cache.clone();
                                let seq2 = seq.clone();
                                let ok = d.start(want, move |jpeg| {
                                    if let Ok(mut g) = cache2.lock() {
                                        *g = jpeg;
                                        seq2.fetch_add(1, Ordering::Relaxed);
                                    }
                                });
                                if ok {
                                    codec = want.to_string();
                                    log(&app, &format!("解码切换到 {}", want.to_uppercase()));
                                }
                            }
                            d.feed(&csd0);
                            d.feed(&csd1);
                        }
                    }
                    proto::T_VIDEO_DATA => {
                        if debug {
                            dbg_n += 1;
                            if dbg_n <= 5 || dbg_n % 60 == 0 {
                                eprintln!("[dbg] T_VIDEO_DATA #{} len={}", dbg_n, frame.data.len());
                            }
                        }
                        if use_ffmpeg {
                            let mut r = Reader::new(&frame.data);
                            let _pts = r.i64();
                            let _flags = r.i32();
                            let au = r.bytes();
                            if let Ok(mut d) = decoder.lock() {
                                d.feed(&au);
                            }
                        }
                    }
                    proto::T_STATS => {
                        let mut r = Reader::new(&frame.data);
                        let fps = r.i32();
                        let kbps = r.i32();
                        stats_fps.store(fps.max(0) as u64, Ordering::Relaxed);
                        stats_kbps.store(kbps.max(0) as u64, Ordering::Relaxed);
                        let _ = app.emit("vanta:stats", StatsEvent { fps, kbps });
                    }
                    proto::T_LOG => {
                        let mut r = Reader::new(&frame.data);
                        let msg = r.utf();
                        log(&app, &format!("对端: {msg}"));
                    }
                    proto::T_CLIP_DATA => {
                        let mut r = Reader::new(&frame.data);
                        let text = r.utf();
                        let _ = app.emit("vanta:clip", serde_json::json!({ "text": text }));
                    }
                    proto::T_FILE_LIST_RESP => {
                        let mut r = Reader::new(&frame.data);
                        let path = r.utf();
                        let n = r.i32();
                        let mut rows = Vec::new();
                        for _ in 0..n.max(0) {
                            let name = r.utf();
                            let size = r.i64();
                            let dir = (r.i32() & 1) != 0;
                            rows.push(serde_json::json!({
                                "name": name, "size": size, "dir": dir
                            }));
                        }
                        let _ = app.emit(
                            "vanta:files",
                            serde_json::json!({ "path": path, "rows": rows }),
                        );
                    }
                    proto::T_FILE_PULL_BEGIN => {
                        let mut r = Reader::new(&frame.data);
                        let name = r.utf();
                        let size = r.i64();
                        let dir = download_dir();
                        let _ = std::fs::create_dir_all(&dir);
                        let target = dir.join(sanitize(&name));
                        match std::fs::File::create(&target) {
                            Ok(f) => {
                                if let Ok(mut g) = pull.lock() {
                                    *g = Some(f);
                                }
                                log(&app, &format!("开始接收 {name}（{size} 字节）→ {}", target.display()));
                            }
                            Err(e) => log(&app, &format!("创建文件失败: {e}")),
                        }
                        down_total.store(size.max(0) as u64, Ordering::Relaxed);
                        down_done.store(0, Ordering::Relaxed);
                        if let Ok(mut g) = down_name.lock() {
                            *g = name.clone();
                        }
                        let _ = app.emit(
                            "vanta:pull",
                            serde_json::json!({ "name": name, "size": size, "state": "begin" }),
                        );
                    }
                    proto::T_FILE_PULL_CHUNK => {
                        if let Ok(mut g) = pull.lock() {
                            if let Some(f) = g.as_mut() {
                                use std::io::Write as _;
                                let _ = f.write_all(&frame.data);
                            }
                        }
                        down_done.fetch_add(frame.data.len() as u64, Ordering::Relaxed);
                    }
                    proto::T_FILE_PULL_END => {
                        if let Ok(mut g) = pull.lock() {
                            if let Some(mut f) = g.take() {
                                use std::io::Write as _;
                                let _ = f.flush();
                            }
                        }
                        log(&app, "文件下载完成");
                        let _ = app.emit("vanta:pull", serde_json::json!({ "state": "done" }));
                    }
                    proto::T_FILE_PULL_ERR => {
                        let mut r = Reader::new(&frame.data);
                        let msg = r.utf();
                        if let Ok(mut g) = pull.lock() {
                            *g = None;
                        }
                        log(&app, &format!("下载失败: {msg}"));
                        let _ = app.emit(
                            "vanta:pull",
                            serde_json::json!({ "state": "error", "msg": msg }),
                        );
                    }
                    proto::T_PING => {
                        let _ = out.frame(proto::T_PONG, &[]);
                    }
                    proto::T_PONG => {
                        let sent = ping_at.load(Ordering::Relaxed);
                        if sent > 0 {
                            let now = now_ms();
                            if now >= sent {
                                rtt.store(now - sent, Ordering::Relaxed);
                            }
                        }
                    }
                    _ => {}
                },
                Err(e) => {
                    if connected.load(Ordering::Relaxed) {
                        connected.store(false, Ordering::Relaxed);
                        log(&app, &format!("连接中断: {e}"));
                        let _ = app.emit(
                            "vanta:closed",
                            serde_json::json!({ "reason": e.to_string() }),
                        );
                    }
                    if let Ok(mut d) = decoder.lock() {
                        d.stop();
                    }
                    break;
                }
            }
        });
    }

    fn spawn_keepalive(&self, out: Arc<Out>) {
        let connected = self.connected.clone();
        let ping_at = self.ping_at.clone();
        std::thread::spawn(move || {
            while connected.load(Ordering::Relaxed) {
                std::thread::sleep(Duration::from_secs(4));
                if !connected.load(Ordering::Relaxed) {
                    break;
                }
                ping_at.store(now_ms(), Ordering::Relaxed);
                if out.frame(proto::T_PING, &[]).is_err() {
                    break;
                }
            }
        });
    }

    pub fn disconnect(&mut self, reason: String) {
        // 先把被控端屏幕恢复，再断开
        if self.privacy.load(Ordering::Relaxed) {
            if let Some(out) = self.out.as_ref() {
                let _ = out.frame(proto::T_PRIVACY, &[0]);
            }
            self.privacy.store(false, Ordering::Relaxed);
        }
        if let Some(out) = self.out.take() {
            let _ = out.frame(proto::T_BYE, &[]);
        }
        self.connected.store(false, Ordering::Relaxed);
        self.rtt_ms.store(0, Ordering::Relaxed);
        self.fps.store(0, Ordering::Relaxed);
        self.kbps.store(0, Ordering::Relaxed);
        if let Ok(mut d) = self.decoder.lock() {
            d.stop();
        }
        let _ = reason;
    }

    fn write(&self, kind: u8, payload: &[u8]) -> Result<(), String> {
        let out = self.out.as_ref().ok_or_else(|| "未连接".to_string())?;
        out.frame(kind, payload).map_err(|e| e.to_string())
    }

    pub fn send_touch(&self, x: i32, y: i32, action: u8) -> Result<(), String> {
        let payload = if action == 0 {
            Writer::new().i32(0).done()
        } else {
            Writer::new()
                .i32(1)
                .i32(0)
                .f32(x as f32)
                .f32(y as f32)
                .done()
        };
        self.write(proto::T_TOUCH, &payload)
    }

    pub fn send_key(&self, code: i32) -> Result<(), String> {
        self.write(proto::T_KEY, &Writer::new().i32(code).i32(0).done())?;
        let _ = self.write(proto::T_KEY, &Writer::new().i32(code).i32(1).done());
        Ok(())
    }

    pub fn send_text(&self, text: &str) -> Result<(), String> {
        self.write(proto::T_TEXT, &Writer::new().utf(text).done())
    }

    pub fn set_quality(&self, bitrate: i32, divisor: i32) -> Result<(), String> {
        self.write(
            proto::T_QUALITY,
            &Writer::new().i32(bitrate).i32(divisor).done(),
        )
    }

    pub fn set_codec(&self, codec: i32) -> Result<(), String> {
        self.write(proto::T_CODEC_REQ, &Writer::new().i32(codec).done())
    }

    pub fn set_audio(&self, on: bool) -> Result<(), String> {
        self.write(
            proto::T_AUDIO_ON,
            &Writer::new().i32(if on { 1 } else { 0 }).done(),
        )
    }

    pub fn clip_set(&self, text: &str) -> Result<(), String> {
        self.write(proto::T_CLIP_SET, &Writer::new().utf(text).done())
    }

    pub fn clip_get(&self) -> Result<(), String> {
        self.write(proto::T_CLIP_GET, &[])
    }

    /* ------------------------- 文件 ------------------------- */

    pub fn list_files(&self, path: &str) -> Result<(), String> {
        self.write(proto::T_FILE_LIST_REQ, &Writer::new().utf(path).done())
    }

    pub fn pull_file(&self, path: &str) -> Result<(), String> {
        self.write(proto::T_FILE_PULL_REQ, &Writer::new().utf(path).done())
    }

    /// 把本机文件推给被控端（阻塞式，调用方放到线程里跑）。
    pub fn push_file(&self, path: &str) -> Result<u64, String> {
        use std::io::Read as _;
        let p = std::path::Path::new(path);
        let name = p
            .file_name()
            .map(|s| s.to_string_lossy().to_string())
            .ok_or_else(|| "文件名无效".to_string())?;
        let size = std::fs::metadata(p).map(|m| m.len() as i64).unwrap_or(-1);
        let mut f = std::fs::File::open(p).map_err(|e| format!("打开文件失败: {e}"))?;
        if let Ok(mut g) = self.up_name.lock() {
            *g = name.clone();
        }
        self.up_total.store(size.max(0) as u64, Ordering::Relaxed);
        self.up_done.store(0, Ordering::Relaxed);
        self.write(proto::T_FILE_BEGIN, &Writer::new().utf(&name).i64(size).done())?;
        let mut buf = vec![0u8; 48 * 1024];
        let mut sent: u64 = 0;
        loop {
            let n = f.read(&mut buf).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            self.write(proto::T_FILE_CHUNK, &Writer::new().bytes(&buf[..n]).done())?;
            sent += n as u64;
            self.up_done.store(sent, Ordering::Relaxed);
        }
        self.write(proto::T_FILE_END, &[])?;
        Ok(sent)
    }
}

fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// 下载目录：%USERPROFILE%\\Downloads\\VANTA
fn download_dir() -> std::path::PathBuf {
    let home = std::env::var("USERPROFILE")
        .or_else(|_| std::env::var("HOME"))
        .unwrap_or_else(|_| ".".to_string());
    std::path::Path::new(&home).join("Downloads").join("VANTA")
}

/// 去掉文件名里的路径分隔符，避免写到目录外
fn sanitize(name: &str) -> String {
    name.chars()
        .map(|c| if c == '/' || c == '\\' || c == ':' { '_' } else { c })
        .collect()
}

pub(crate) fn log(app: &AppHandle, msg: &str) {
    let _ = app.emit(
        "vanta:log",
        LogEvent {
            msg: msg.to_string(),
        },
    );
}
