//! 一条被控端连接：握手、读循环、心跳、输入下发。
//!
//! 里程碑 1：局域网直连 + JPEG 帧直传（被控端自带 JPEG 模式），
//! 后续再接中继 TLS 与 ffmpeg 硬解。

use crate::proto::{self, Reader, Writer};
use base64::Engine;
use std::io::Write;
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tauri::{AppHandle, Emitter};

pub struct Session {
    stream: Option<TcpStream>,
    connected: Arc<AtomicBool>,
    peer: String,
    remote_w: i32,
    remote_h: i32,
}

#[derive(Clone, serde::Serialize)]
struct FrameEvent {
    width: i32,
    height: i32,
    jpeg: String,
}

#[derive(Clone, serde::Serialize)]
struct StatsEvent {
    fps: i32,
    kbps: i32,
}

#[derive(Clone, serde::Serialize)]
struct LogEvent {
    msg: String,
}

impl Session {
    pub fn new() -> Self {
        Self {
            stream: None,
            connected: Arc::new(AtomicBool::new(false)),
            peer: String::new(),
            remote_w: 1600,
            remote_h: 900,
        }
    }

    pub fn is_connected(&self) -> bool {
        self.connected.load(Ordering::Relaxed)
    }

    pub fn connect(
        &mut self,
        app: AppHandle,
        host: String,
        port: u16,
        pin: String,
        relay: bool,
        device_code: String,
        _tls: bool,
    ) -> Result<(), String> {
        if self.is_connected() {
            self.disconnect("重新连接".into());
        }
        if relay {
            log(&app, "中继模式暂未移植到 Tauri 版，请先用局域网直连");
            return Err("中继模式暂未移植".into());
        }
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
        let mut writer = stream.try_clone().map_err(|e| e.to_string())?;

        // 握手：i(VERSION) utf(名字) utf(pin)
        let hello = Writer::new()
            .i32(proto::VERSION)
            .utf("VANTA PC (Tauri)")
            .utf(&pin)
            .done();
        proto::write_frame(&mut writer, proto::T_HELLO, &hello).map_err(|e| e.to_string())?;

        let mut reader = stream.try_clone().map_err(|e| e.to_string())?;
        reader
            .set_read_timeout(Some(Duration::from_secs(10)))
            .ok();
        let frame = proto::read_frame(&mut reader).map_err(|e| format!("握手失败: {e}"))?;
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
        let _ = reader.set_read_timeout(None);

        self.remote_w = if w > 0 { w } else { 1600 };
        self.remote_h = if h > 0 { h } else { 900 };
        self.peer = dev.clone();
        self.connected.store(true, Ordering::Relaxed);

        // 里程碑 1 用 JPEG 直传：T_VIDEO_FMT = 2
        proto::write_frame(&mut writer, proto::T_VIDEO_FMT, &Writer::new().i32(2).done())
            .map_err(|e| e.to_string())?;

        let _ = app.emit(
            "vanta:connected",
            serde_json::json!({ "device": dev, "width": self.remote_w, "height": self.remote_h }),
        );
        log(&app, &format!("已连接 {dev}（{w}x{h}）"));

        self.stream = Some(writer);
        self.spawn_reader(app.clone(), reader);
        self.spawn_keepalive(app, stream);
        Ok(())
    }

    fn spawn_reader(&self, app: AppHandle, mut reader: TcpStream) {
        let connected = self.connected.clone();
        std::thread::spawn(move || {
            loop {
                if !connected.load(Ordering::Relaxed) {
                    break;
                }
                match proto::read_frame(&mut reader) {
                    Ok(frame) => match frame.kind {
                        proto::T_JPEG_FRAME => {
                            let mut r = Reader::new(&frame.data);
                            let w = r.i32();
                            let h = r.i32();
                            let _ts = r.i64();
                            let jpeg = r.bytes();
                            let b64 = base64::engine::general_purpose::STANDARD.encode(&jpeg);
                            let _ = app.emit(
                                "vanta:frame",
                                FrameEvent {
                                    width: w,
                                    height: h,
                                    jpeg: b64,
                                },
                            );
                        }
                        proto::T_STATS => {
                            let mut r = Reader::new(&frame.data);
                            let fps = r.i32();
                            let kbps = r.i32();
                            let _ = app.emit("vanta:stats", StatsEvent { fps, kbps });
                        }
                        proto::T_LOG => {
                            let mut r = Reader::new(&frame.data);
                            let msg = r.utf();
                            log(&app, &format!("对端: {msg}"));
                        }
                        proto::T_PING => {}
                        proto::T_VIDEO_CONFIG => {
                            // 被控端仍在推 H.264 时提示一次；JPEG 模式不会到这里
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
                        break;
                    }
                }
            }
        });
    }

    fn spawn_keepalive(&self, _app: AppHandle, mut stream: TcpStream) {
        let connected = self.connected.clone();
        std::thread::spawn(move || {
            while connected.load(Ordering::Relaxed) {
                std::thread::sleep(Duration::from_secs(8));
                if !connected.load(Ordering::Relaxed) {
                    break;
                }
                if proto::write_frame(&mut stream, proto::T_PING, &[]).is_err() {
                    break;
                }
            }
        });
    }

    pub fn disconnect(&mut self, reason: String) {
        if self.stream.is_some() {
            if let Some(mut s) = self.stream.take() {
                let _ = proto::write_frame(&mut s, proto::T_BYE, &[]);
            }
        }
        self.connected.store(false, Ordering::Relaxed);
        self.peer.clear();
        let _ = reason;
    }

    fn write(&self, kind: u8, payload: &[u8]) -> Result<(), String> {
        let mut s = self
            .stream
            .as_ref()
            .ok_or_else(|| "未连接".to_string())?
            .try_clone()
            .map_err(|e| e.to_string())?;
        proto::write_frame(&mut s, kind, payload).map_err(|e| e.to_string())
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
}

fn log(app: &AppHandle, msg: &str) {
    let _ = app.emit(
        "vanta:log",
        LogEvent {
            msg: msg.to_string(),
        },
    );
}

/// 给命令层留一个可变 writer（当前实现里直接 clone stream，不需要额外锁）。
#[allow(dead_code)]
fn flush_noop(mut s: TcpStream) {
    let _ = s.flush();
}
