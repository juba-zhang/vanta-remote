//! 一条被控端连接：握手、读循环、心跳、输入下发。
//!
//! 画面优先走 ffmpeg（H.264/H.265 → JPEG），找不到 ffmpeg 就退回被控端的 JPEG 直传模式。

use crate::ffmpeg::{find_ffmpeg, Decoder};
use crate::proto::{self, Reader, Writer};
use base64::Engine;
use std::io::Write;
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tauri::{AppHandle, Emitter};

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

pub struct Session {
    stream: Option<TcpStream>,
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
            stream: None,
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

    pub fn frame_dims(&self) -> (i32, i32) {
        self.dims.lock().map(|d| *d).unwrap_or((1600, 900))
    }

    pub fn ffmpeg_path(&self) -> Option<String> {
        self.ffmpeg_path.clone()
    }

    pub fn connect(
        &mut self,
        app: AppHandle,
        host: String,
        port: u16,
        pin: String,
        relay: bool,
        _device_code: String,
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

        let hello = Writer::new()
            .i32(proto::VERSION)
            .utf("VANTA PC (Tauri)")
            .utf(&pin)
            .done();
        proto::write_frame(&mut writer, proto::T_HELLO, &hello).map_err(|e| e.to_string())?;

        let mut reader = stream.try_clone().map_err(|e| e.to_string())?;
        reader.set_read_timeout(Some(Duration::from_secs(10))).ok();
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
        self.connected.store(true, Ordering::Relaxed);

        // 选画面模式：有 ffmpeg 就要编码流，否则让被控端直接发 JPEG
        self.use_ffmpeg = self.ffmpeg_path.is_some();
        if self.use_ffmpeg {
            let mut d = self.decoder.lock().unwrap();
            d.set_size(self.remote_w, self.remote_h);
            let app_sink = app.clone();
            let dw = self.remote_w;
            let dh = self.remote_h;
            let cache = self.latest.clone();
            let seq = self.seq.clone();
            let _ = (app_sink, dw, dh, &cache, &seq);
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
        proto::write_frame(&mut writer, proto::T_VIDEO_FMT, &Writer::new().i32(fmt).done())
            .map_err(|e| e.to_string())?;

        let _ = app.emit(
            "vanta:connected",
            serde_json::json!({ "device": dev, "width": self.remote_w, "height": self.remote_h,
                                "mode": if self.use_ffmpeg { "ffmpeg" } else { "jpeg" } }),
        );
        log(&app, &format!("已连接 {dev}（{w}x{h}）"));

        self.stream = Some(writer);
        self.spawn_reader(app.clone(), reader);
        self.spawn_keepalive(stream);
        Ok(())
    }

    fn spawn_reader(&self, app: AppHandle, mut reader: TcpStream) {
        let connected = self.connected.clone();
        let decoder = self.decoder.clone();
        let cache = self.latest.clone();
        let seq = self.seq.clone();
        let dims = self.dims.clone();
        let use_ffmpeg = self.use_ffmpeg;
        let size = (self.remote_w, self.remote_h);
        let mut codec = self.codec.clone();
        let mut dbg_n: u64 = 0;
        std::thread::spawn(move || loop {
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
                        if std::env::var("VANTA_DEBUG").is_ok() {
                            eprintln!("[dbg] T_VIDEO_CONFIG codec={} {}x{} csd0={} csd1={}",
                                want, vw, vh, csd0.len(), csd1.len());
                        }
                        if use_ffmpeg {
                            let mut d = decoder.lock().unwrap();
                            d.set_size(vw, vh);
                            if want != codec || !d.is_running() {
                                let app_sink = app.clone();
                                let cache2 = cache.clone();
                                let seq2 = seq.clone();
                                let dw = if vw > 0 { vw } else { size.0 };
                                let dh = if vh > 0 { vh } else { size.1 };
                                let _ = (app_sink, dw, dh);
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
                        if std::env::var("VANTA_DEBUG").is_ok() {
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
                        let _ = app.emit("vanta:stats", StatsEvent { fps, kbps });
                    }
                    proto::T_LOG => {
                        let mut r = Reader::new(&frame.data);
                        let msg = r.utf();
                        log(&app, &format!("对端: {msg}"));
                    }
                    _ => {}
                },
                Err(e) => {
                    if connected.load(Ordering::Relaxed) {
                        connected.store(false, Ordering::Relaxed);
                        log(&app, &format!("连接中断: {e}"));
                        let _ = app.emit("vanta:closed", serde_json::json!({ "reason": e.to_string() }));
                    }
                    if let Ok(mut d) = decoder.lock() {
                        d.stop();
                    }
                    break;
                }
            }
        });
    }

    fn spawn_keepalive(&self, mut stream: TcpStream) {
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
        if let Some(mut s) = self.stream.take() {
            let _ = proto::write_frame(&mut s, proto::T_BYE, &[]);
        }
        self.connected.store(false, Ordering::Relaxed);
        if let Ok(mut d) = self.decoder.lock() {
            d.stop();
        }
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
        self.write(proto::T_QUALITY, &Writer::new().i32(bitrate).i32(divisor).done())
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

/// 供命令层查询解码状态
#[allow(dead_code)]
pub fn decoder_frames(decoder: &Arc<Mutex<Decoder>>) -> u64 {
    decoder.lock().map(|d| d.frames()).unwrap_or(0)
}

#[allow(dead_code)]
fn _unused(mut s: TcpStream) {
    let _ = s.flush();
}
