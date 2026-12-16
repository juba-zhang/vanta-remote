//! 本机被控服务：让手机端的 VANTA 控制这台电脑。
//!
//! 流程与安卓被控端一致：TCP 监听 → T_HELLO 校验 PIN → T_HELLO_RESP →
//! 推 H.264（ffmpeg gdigrab 采集桌面）→ 收 T_TOUCH/T_KEY/T_TEXT 注入键鼠 →
//! 每秒发 T_STATS。画面格式：
//!   T_VIDEO_CONFIG: i(codec) i(w) i(h) i(rotation) bytes(sps) bytes(pps)
//!   T_VIDEO_DATA  : l(ptsUs) i(keyframe) bytes(annexB)

use crate::proto::{self, Reader, Writer};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter};

pub struct Host {
    running: Arc<AtomicBool>,
    kill: Arc<AtomicBool>,
    controlled: Arc<AtomicBool>,
    pin: Arc<Mutex<String>>,
    port: Arc<AtomicU32>,
    since: Arc<Mutex<Option<Instant>>>,
    device: Arc<Mutex<String>>,
    stop_flag: Arc<AtomicBool>,
}

#[derive(Clone)]
struct Shared {
    app: Option<AppHandle>,
    controlled: Arc<AtomicBool>,
    device: Arc<Mutex<String>>,
    since: Arc<Mutex<Option<Instant>>>,
    pin: Arc<Mutex<String>>,
}

impl Host {
    pub fn new() -> Self {
        Self {
            running: Arc::new(AtomicBool::new(false)),
            kill: Arc::new(AtomicBool::new(false)),
            controlled: Arc::new(AtomicBool::new(false)),
            pin: Arc::new(Mutex::new(String::new())),
            port: Arc::new(AtomicU32::new(
                std::env::var("VANTA_HOST_PORT")
                    .ok()
                    .and_then(|v| v.parse().ok())
                    .unwrap_or(9200),
            )),
            since: Arc::new(Mutex::new(None)),
            device: Arc::new(Mutex::new(String::new())),
            stop_flag: Arc::new(AtomicBool::new(false)),
        }
    }

    pub fn is_running(&self) -> bool {
        self.running.load(Ordering::Relaxed)
    }

    pub fn is_controlled(&self) -> bool {
        self.controlled.load(Ordering::Relaxed)
    }

    pub fn pin(&self) -> String {
        self.pin.lock().map(|p| p.clone()).unwrap_or_default()
    }

    /// 换识别码（账号心跳拿到的 verify_code 会写进来，保证控制端用同一串数字）
    pub fn set_pin(&self, new_pin: String) {
        if new_pin.len() == 6 && new_pin.chars().all(|c| c.is_ascii_digit()) {
            if let Ok(mut p) = self.pin.lock() {
                *p = new_pin;
            }
        }
    }

    pub fn port(&self) -> u16 {
        self.port.load(Ordering::Relaxed) as u16
    }

    /// 改监听端口（只在未启动时生效）
    pub fn set_port(&self, port: u16) {
        if !self.is_running() && port > 0 {
            self.port.store(port as u32, Ordering::Relaxed);
        }
    }

    pub fn controlled_by(&self) -> String {
        self.device.lock().map(|d| d.clone()).unwrap_or_default()
    }

    pub fn controlled_seconds(&self) -> u64 {
        match self.since.lock() {
            Ok(g) => g.map(|t| t.elapsed().as_secs()).unwrap_or(0),
            Err(_) => 0,
        }
    }

    /// 启动被控服务：生成识别码并在后台监听。
    pub fn start(&mut self, app: Option<AppHandle>) -> Result<String, String> {
        self.start_with_pin(app, None)
    }

    /// 同上，但可以指定识别码（设置里开了「固定识别码」时用）。
    pub fn start_with_pin(
        &mut self,
        app: Option<AppHandle>,
        pin: Option<String>,
    ) -> Result<String, String> {
        if self.is_running() {
            return Ok(self.pin());
        }
        let pin = match pin {
            Some(p) if p.len() == 6 && p.chars().all(|c| c.is_ascii_digit()) => p,
            _ => new_pin(),
        };
        if let Ok(mut p) = self.pin.lock() {
            *p = pin.clone();
        }
        let port = self.port();
        let listener = TcpListener::bind(("0.0.0.0", port))
            .map_err(|e| format!("端口 {port} 被占用: {e}"))?;
        listener
            .set_nonblocking(true)
            .map_err(|e| format!("设置非阻塞失败: {e}"))?;
        self.running.store(true, Ordering::Relaxed);
        self.stop_flag.store(false, Ordering::Relaxed);

        let shared = Shared {
            app,
            controlled: self.controlled.clone(),
            device: self.device.clone(),
            since: self.since.clone(),
            pin: self.pin.clone(),
        };
        let running = self.running.clone();
        let stop = self.stop_flag.clone();
        let kill = self.kill.clone();
        std::thread::spawn(move || loop {
            if stop.load(Ordering::Relaxed) || !running.load(Ordering::Relaxed) {
                break;
            }
            match listener.accept() {
                Ok((stream, addr)) => {
                    // 监听套接字是非阻塞的，accept 出来的连接会继承该属性，
                    // 必须显式改回阻塞，否则写数据会报 WSAEWOULDBLOCK(10035)
                    let _ = stream.set_nonblocking(false);
                    let sh = shared.clone();
                    let stop2 = stop.clone();
                    let kill2 = kill.clone();
                    kill2.store(false, Ordering::Relaxed);
                    let app = sh.app.clone();
                    if let Some(a) = &app {
                        let _ = a.emit(
                            "vanta:log",
                            serde_json::json!({ "msg": format!("控制端接入: {addr}") }),
                        );
                    }
                    std::thread::spawn(move || {
                        if let Err(e) = serve(stream, sh.clone(), stop2, kill2.clone()) {
                            if let Some(a) = &sh.app {
                                let _ = a.emit(
                                    "vanta:log",
                                    serde_json::json!({ "msg": format!("被控会话结束: {e}") }),
                                );
                            }
                        }
                        sh.controlled.store(false, Ordering::Relaxed);
                        if let Ok(mut s) = sh.since.lock() {
                            *s = None;
                        }
                        if let Ok(mut d) = sh.device.lock() {
                            d.clear();
                        }
                        if let Some(a) = &sh.app {
                            let pin = sh.pin.lock().map(|p| p.clone()).unwrap_or_default();
                            let _ = a.emit(
                                "vanta:host",
                                serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
                            );
                        }
                    });
                }
                Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(120));
                }
                Err(_) => std::thread::sleep(Duration::from_millis(300)),
            }
        });
        Ok(pin)
    }

    /// 断开当前所有控制端（不关闭被控服务）
    pub fn disconnect_all(&self) {
        self.kill.store(true, Ordering::Relaxed);
    }

    pub fn stop(&mut self) {
        self.running.store(false, Ordering::Relaxed);
        self.stop_flag.store(true, Ordering::Relaxed);
        self.kill.store(true, Ordering::Relaxed);
        self.controlled.store(false, Ordering::Relaxed);
        if let Ok(mut p) = self.pin.lock() {
            p.clear();
        }
        if let Ok(mut s) = self.since.lock() {
            *s = None;
        }
        if let Ok(mut d) = self.device.lock() {
            d.clear();
        }
    }
}

impl Drop for Host {
    fn drop(&mut self) {
        self.stop();
    }
}

fn new_pin() -> String {
    use std::time::{SystemTime, UNIX_EPOCH};
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.subsec_nanos())
        .unwrap_or(0);
    format!("{:06}", 100000 + (nanos % 900000))
}

/* --------------------------- 一次被控会话 --------------------------- */

fn serve(
    mut stream: TcpStream,
    sh: Shared,
    stop: Arc<AtomicBool>,
    kill: Arc<AtomicBool>,
) -> Result<(), String> {
    stream.set_nodelay(true).ok();
    stream
        .set_read_timeout(Some(Duration::from_secs(15)))
        .map_err(|e| e.to_string())?;

    // 1. 握手
    let frame = proto::read_frame(&mut stream).map_err(|e| format!("读取握手失败: {e}"))?;
    if frame.kind != proto::T_HELLO {
        return Err(format!("期望 HELLO，收到 0x{:02X}", frame.kind));
    }
    let mut r = Reader::new(&frame.data);
    let _ver = r.i32();
    let client = r.utf();
    let got_pin = r.utf();
    let expect = sh.pin.lock().map(|p| p.clone()).unwrap_or_default();
    println!("[serve] 握手 got_pin='{}' expect='{}' client='{}'", got_pin, expect, client);
    let _ = std::io::Write::flush(&mut std::io::stdout());
    if !expect.is_empty() && got_pin != expect {
        let w = Writer::new()
            .i32(proto::ST_BAD_PIN)
            .utf(&host_name())
            .i32(0)
            .i32(0)
            .i32(0)
            .i32(0)
            .utf("PIN 错误")
            .done();
        let _ = proto::write_frame(&mut stream, proto::T_HELLO_RESP, &w);
        return Err("PIN 错误".into());
    }

    let (w_px, h_px) = screen_size();
    let resp = Writer::new()
        .i32(proto::ST_OK)
        .utf(&host_name())
        .i32(1)
        .i32(w_px)
        .i32(h_px)
        .i32(0)
        .utf("ok")
        .done();
    proto::write_frame(&mut stream, proto::T_HELLO_RESP, &resp).map_err(|e| e.to_string())?;
    stream.set_read_timeout(Some(Duration::from_millis(400))).ok();

    sh.controlled.store(true, Ordering::Relaxed);
    if let Ok(mut s) = sh.since.lock() {
        *s = Some(Instant::now());
    }
    if let Ok(mut d) = sh.device.lock() {
        *d = client.clone();
    }
    if let Some(a) = &sh.app {
        let _ = a.emit(
            "vanta:log",
            serde_json::json!({ "msg": format!("{client} 已接入，开始推流") }),
        );
        let pin = sh.pin.lock().map(|p| p.clone()).unwrap_or_default();
        let r = a.emit(
            "vanta:host",
            serde_json::json!({ "state": "controlled", "pin": pin, "device": client, "seconds": 0 }),
        );
        println!("[serve] 发出 controlled 事件 pin={pin} err={:?}", r.err());
        let _ = std::io::Write::flush(&mut std::io::stdout());
    }

    // 2. 采集 + 推流（子线程）
    let out = Arc::new(Mutex::new(stream.try_clone().map_err(|e| e.to_string())?));
    let alive = Arc::new(AtomicBool::new(true));
    let capture = Arc::new(Mutex::new(None::<Child>));
    {
        let out2 = out.clone();
        let alive2 = alive.clone();
        let capture2 = capture.clone();
        let app2 = sh.app.clone();
        std::thread::spawn(move || {
            capture_loop(w_px, h_px, out2, alive2, capture2, app2);
        });
    }

    // 3. 收控制指令
    let mut pong = Vec::new();
    loop {
        if stop.load(Ordering::Relaxed) || !alive.load(Ordering::Relaxed) || kill.load(Ordering::Relaxed) {
            break;
        }
        match proto::read_frame(&mut stream) {
            Ok(f) => match f.kind {
                proto::T_PING => {
                    if let Ok(mut g) = out.lock() { let _ = proto::write_frame(&mut *g, proto::T_PONG, &[]); }
                }
                proto::T_TOUCH => {
                    let mut r = Reader::new(&f.data);
                    let n = r.i32();
                    let mut pts = Vec::new();
                    for _ in 0..n.clamp(0, 10) {
                        let _id = r.i32();
                        let x = r.f32();
                        let y = r.f32();
                        pts.push((x, y));
                    }
                    if n <= 0 {
                        inject::mouse_up();
                    } else if let Some((x, y)) = pts.first() {
                        inject::mouse_to(*x, *y, w_px, h_px);
                    }
                }
                proto::T_KEY => {
                    let mut r = Reader::new(&f.data);
                    let code = r.i32();
                    let down = r.i32() == 0;
                    inject::android_key(code, down);
                }
                proto::T_TEXT => {
                    let mut r = Reader::new(&f.data);
                    let text = r.utf();
                    inject::typing(&text);
                }
                proto::T_QUALITY => {
                    let mut r = Reader::new(&f.data);
                    let bitrate = r.i32();
                    let _div = r.i32();
                    // 重启采集以应用新码率
                    if let Some(mut c) = capture.lock().unwrap().take() {
                        let _ = c.kill();
                        let _ = c.wait();
                    }
                    let out2 = out.clone();
                    let alive2 = alive.clone();
                    let capture2 = capture.clone();
                    let app2 = sh.app.clone();
                    let br = bitrate.max(500_000);
                    std::thread::spawn(move || {
                        capture_once(w_px, h_px, br, out2, alive2, capture2, app2);
                    });
                }
                proto::T_CODEC_REQ => {
                    // PC 端固定 H.264（gdigrab + libx264）；忽略切换请求
                }
                proto::T_CLIP_GET => {
                    if let Some(text) = read_clipboard() {
                        let w = Writer::new().utf(&text).done();
                        if let Ok(mut g) = out.lock() { let _ = proto::write_frame(&mut *g, proto::T_CLIP_DATA, &w); }
                    }
                }
                proto::T_CLIP_SET => {
                    let mut r = Reader::new(&f.data);
                    let text = r.utf();
                    let _ = write_clipboard(&text);
                }
                proto::T_BYE => break,
                proto::T_JPEG_START => { /* 不支持 JPEG 模式，保持 H.264 */ }
                _ => {}
            },
            Err(ref e)
                if e.kind() == std::io::ErrorKind::WouldBlock
                    || e.kind() == std::io::ErrorKind::TimedOut =>
            {
                // 定期发统计
                if pong.is_empty() {
                    let (fps, kbps) = stats_take();
                    let w = Writer::new().i32(fps).i32(kbps).done();
                    let sent = match out.lock() {
                        Ok(mut g) => match proto::write_frame(&mut *g, proto::T_STATS, &w) {
                            Ok(_) => true,
                            Err(e) => {
                                println!("[serve] 发统计失败: {e}");
                                let _ = std::io::Write::flush(&mut std::io::stdout());
                                false
                            }
                        },
                        Err(_) => {
                            println!("[serve] 统计路径 out 锁中毒 → 结束会话");
                            let _ = std::io::Write::flush(&mut std::io::stdout());
                            false
                        }
                    };
                    if sent {
                        pong.push(1u8);
                        continue;
                    }
                    break;
                }
                pong.clear();
            }
            Err(e) => {
                println!("[serve] 输入循环结束: {e}");
                let _ = std::io::Write::flush(&mut std::io::stdout());
                break;
            }
        }
    }

    println!("[serve] 会话收尾（alive={}）", alive.load(Ordering::Relaxed));
    let _ = std::io::Write::flush(&mut std::io::stdout());
    alive.store(false, Ordering::Relaxed);
    if let Some(mut c) = capture.lock().unwrap().take() {
        let _ = c.kill();
        let _ = c.wait();
    }
    Ok(())
}


/* --------------------------- 采集与推流 --------------------------- */

static FRAMES: AtomicU32 = AtomicU32::new(0);
static BYTES: AtomicU32 = AtomicU32::new(0);
static LAST_STATS: Mutex<Option<(Instant, u32, u32)>> = Mutex::new(None);

fn stats_take() -> (i32, i32) {
    let now = Instant::now();
    let frames = FRAMES.swap(0, Ordering::Relaxed);
    let bytes = BYTES.swap(0, Ordering::Relaxed);
    let mut g = LAST_STATS.lock().unwrap();
    let dt = g.map(|(t, _, _)| now.duration_since(t).as_secs_f32().max(0.001));
    *g = Some((now, frames, bytes));
    match dt {
        Some(dt) => (
            (frames as f32 / dt) as i32,
            (bytes as f32 * 8.0 / 1000.0 / dt) as i32,
        ),
        None => (0, 0),
    }
}

fn ffmpeg_exe() -> std::path::PathBuf {
    crate::ffmpeg::find_ffmpeg().unwrap_or_else(|| "ffmpeg".into())
}

/// 启动一次采集（码率变化时重启）。
fn capture_once(
    w: i32,
    h: i32,
    bitrate: i32,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    capture: Arc<Mutex<Option<Child>>>,
    app: Option<AppHandle>,
) {
    // 优先 H.264：1080p30 只需几 Mbps，比 JPEG 直传（12fps ~19Mbps）省得多。
    // 只有编码器起不来（一帧都没推出且会话还没结束）时才退回 JPEG。
    let sent = capture_h264(w, h, bitrate, out.clone(), alive.clone(), capture.clone(), app.clone());
    if sent == 0 && alive.load(Ordering::Relaxed) {
        if let Some(a) = &app {
            let _ = a.emit(
                "vanta:log",
                serde_json::json!({ "msg": "H.264 采集失败，退回 JPEG 直传" }),
            );
        }
        capture_jpeg(w, h, bitrate, out, alive, capture, app);
    }
}

/// H.264 采集：gdigrab 30fps → libx264（ultrafast + zerolatency，4 线程切片）。
fn capture_h264(
    w: i32,
    h: i32,
    bitrate: i32,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    capture: Arc<Mutex<Option<Child>>>,
    app: Option<AppHandle>,
) -> u64 {
    let br = bitrate.clamp(500_000, 30_000_000);
    let br_s = br.to_string();
    let bufsize = (br as i64 * 2).to_string();
    let mut cmd = Command::new(ffmpeg_exe());
    cmd.args(["-hide_banner", "-loglevel", "error"])
        .args(["-f", "gdigrab", "-framerate", "30", "-i", "desktop"])
        .args(["-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency"])
        .args(["-pix_fmt", "yuv420p"])
        .args(["-b:v", &br_s, "-maxrate", &br_s, "-bufsize", &bufsize])
        .args(["-g", "30", "-keyint_min", "30", "-sc_threshold", "0"])
        .args(["-x264-params", "repeat-headers=1:aud=1"])
        .args(["-threads", "4"])
        .args(["-f", "h264", "pipe:1"])
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => {
            if let Some(a) = &app {
                let _ = a.emit(
                    "vanta:log",
                    serde_json::json!({ "msg": format!("启动 ffmpeg H.264 采集失败: {e}") }),
                );
            }
            return 0;
        }
    };
    let stdout = child.stdout.take();
    if let Some(mut err) = child.stderr.take() {
        let app_err = app.clone();
        std::thread::spawn(move || {
            let mut buf = [0u8; 2048];
            loop {
                match err.read(&mut buf) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => {
                        let text = String::from_utf8_lossy(&buf[..n]).trim().to_string();
                        if text.is_empty() {
                            continue;
                        }
                        println!("[serve] ffmpeg(h264) stderr: {text}");
                        let _ = std::io::Write::flush(&mut std::io::stdout());
                        if let Some(a) = &app_err {
                            let _ = a.emit(
                                "vanta:log",
                                serde_json::json!({ "msg": format!("ffmpeg: {text}") }),
                            );
                        }
                    }
                }
            }
        });
    }
    println!(
        "[serve] ffmpeg H.264 采集已启动 pid={:?} {w}x{h} @{}kbps 30fps",
        child.id(),
        br / 1000
    );
    let _ = std::io::Write::flush(&mut std::io::stdout());
    *capture.lock().unwrap() = Some(child);
    if let Some(a) = &app {
        let _ = a.emit(
            "vanta:log",
            serde_json::json!({ "msg": format!("推流已启动: {w}x{h} H.264 @{}kbps 30fps (gdigrab→libx264)", br / 1000) }),
        );
    }
    match stdout {
        Some(s) => read_h264(s, out, alive, app, w, h),
        None => 0,
    }
}

/// JPEG 回退采集（12fps，按码率映射 JPEG 质量）。
fn capture_jpeg(
    w: i32,
    h: i32,
    bitrate: i32,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    capture: Arc<Mutex<Option<Child>>>,
    app: Option<AppHandle>,
) {
    let mut cmd = Command::new(ffmpeg_exe());
    // 用 JPEG 帧推流：协议里 T_JPEG_FRAME 两边都支持，绕开 SPS/PPS 与 AU 拼装。
    // 输出走本地 TCP 回环（子进程管道在本环境下不可靠）。
    let quality = quality_from_bitrate(bitrate);
    let listener = match TcpListener::bind(("127.0.0.1", 0)) {
        Ok(l) => l,
        Err(e) => {
            if let Some(a) = &app {
                let _ = a.emit("vanta:log", serde_json::json!({ "msg": format!("本地监听失败: {e}") }));
            }
            return;
        }
    };
    let local_port = listener.local_addr().map(|a| a.port()).unwrap_or(9300);
    cmd.args(["-hide_banner", "-loglevel", "error"])
        .args(["-f", "gdigrab", "-framerate", "12", "-i", "desktop"])
        .args(["-f", "image2pipe", "-c:v", "mjpeg", "-q:v", &quality])
        .args(["-pix_fmt", "yuvj420p"]);
    // 诊断开关：VANTA_CAP_FILE=<路径> 时先把码流写文件，用来判断 gdigrab 是否能在本进程里工作
    cmd.args(["pipe:1"]);
    cmd.stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .stdin(Stdio::piped());
    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => {
            if let Some(a) = &app {
                let _ = a.emit(
                    "vanta:log",
                    serde_json::json!({ "msg": format!("启动 ffmpeg 采集失败: {e}") }),
                );
            }
            return;
        }
    };
    let stdout = child.stdout.take();
    if let Some(mut err) = child.stderr.take() {
        let app_err = app.clone();
        std::thread::spawn(move || {
            let mut buf = [0u8; 2048];
            let mut acc = Vec::new();
            loop {
                match err.read(&mut buf) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => {
                        acc.extend_from_slice(&buf[..n]);
                        if true {
                            let text = String::from_utf8_lossy(&acc).to_string();
                            acc.clear();
                            println!("[serve] ffmpeg stderr: {}", text.trim());
                            let _ = std::io::Write::flush(&mut std::io::stdout());
                            if let Some(a) = &app_err {
                                let _ = a.emit(
                                    "vanta:log",
                                    serde_json::json!({ "msg": format!("ffmpeg: {}", text.trim()) }),
                                );
                            }
                        }
                    }
                }
            }
        });
    }
    println!("[serve] ffmpeg 采集已启动 pid={:?} {w}x{h} @{}kbps", child.id(), bitrate/1000);
    let _ = std::io::Write::flush(&mut std::io::stdout());
    *capture.lock().unwrap() = Some(child);
    if let Some(a) = &app {
        let _ = a.emit(
            "vanta:log",
            serde_json::json!({ "msg": format!("推流已启动: {w}x{h} @{}kbps (gdigrab→h264)", bitrate / 1000) }),
        );
    }
    let _ = listener;
    let _ = local_port;
    if let Some(out_stream) = stdout {
        println!("[serve] 开始读取 JPEG 输出");
        let _ = std::io::Write::flush(&mut std::io::stdout());
        read_jpeg(out_stream, out, alive, app, w, h);
        println!("[serve] JPEG 读取循环结束");
        let _ = std::io::Write::flush(&mut std::io::stdout());
    }
}

fn capture_loop(
    w: i32,
    h: i32,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    capture: Arc<Mutex<Option<Child>>>,
    app: Option<AppHandle>,
) {
    capture_once(w, h, 4_000_000, out, alive, capture, app);
}

/// 码率档位 → JPEG 质量（ffmpeg -q:v 2..10，越小越清晰）
fn quality_from_bitrate(bitrate: i32) -> String {
    match bitrate {
        b if b <= 3_000_000 => "7",
        b if b <= 6_000_000 => "5",
        b if b <= 10_000_000 => "4",
        _ => "3",
    }
    .to_string()
}

/// 从 ffmpeg 的 MJPEG 输出里按 SOI/EOI 切帧，用 T_JPEG_FRAME 下发。
fn read_jpeg(
    mut src: impl Read,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    app: Option<AppHandle>,
    w: i32,
    h: i32,
) {
    let mut buf = vec![0u8; 128 * 1024];
    let mut frame: Vec<u8> = Vec::with_capacity(256 * 1024);
    let mut in_frame = false;
    let mut prev_ff = false;
    let mut pts: i64 = 0;
    let mut sent: u64 = 0;
    while alive.load(Ordering::Relaxed) {
        let n = match src.read(&mut buf) {
            Ok(0) | Err(_) => break,
            Ok(n) => n,
        };
        for &b in &buf[..n] {
            if !in_frame {
                if b == 0xFF {
                    frame.clear();
                    frame.push(b);
                    in_frame = true;
                    prev_ff = true;
                }
                continue;
            }
            frame.push(b);
            if prev_ff && b == 0xD9 {
                let jpeg = std::mem::take(&mut frame);
                in_frame = false;
                let payload = Writer::new()
                    .i32(w)
                    .i32(h)
                    .i64(pts)
                    .bytes(&jpeg)
                    .done();
                pts += 83_333;
                match out.lock() {
                    Ok(mut o) => {
                        if let Err(e) = proto::write_frame(&mut *o, proto::T_JPEG_FRAME, &payload) {
                            println!("[serve] 推 JPEG 失败: {e}");
                            let _ = std::io::Write::flush(&mut std::io::stdout());
                            alive.store(false, Ordering::Relaxed);
                            return;
                        }
                    }
                    Err(_) => {
                        println!("[serve] out 互斥锁中毒");
                        let _ = std::io::Write::flush(&mut std::io::stdout());
                        return;
                    }
                }
                sent += 1;
                FRAMES.fetch_add(1, Ordering::Relaxed);
                BYTES.fetch_add(jpeg.len() as u32 + 24, Ordering::Relaxed);
                if sent <= 3 || sent % 60 == 0 {
                    println!("[serve] 已推 JPEG #{sent} {}B", jpeg.len());
                    let _ = std::io::Write::flush(&mut std::io::stdout());
                    if let Some(a) = &app {
                        let _ = a.emit(
                            "vanta:log",
                            serde_json::json!({ "msg": format!("已推 JPEG #{sent} {}KB", jpeg.len()/1024) }),
                        );
                    }
                }
                frame = Vec::with_capacity(256 * 1024);
                prev_ff = false;
                continue;
            }
            prev_ff = b == 0xFF;
            if frame.len() > 4 * 1024 * 1024 {
                frame.clear();
                in_frame = false;
            }
        }
    }
}

/// H.264 访问单元拼装器：以 AUD（NAL 9）为单位切 AU。
/// libx264 + `-tune zerolatency` 一帧会切成多个 slice（每个都是 NAL 1/5），
/// 所以不能按「遇到 VCL 就结束一帧」来分，必须等下一个 AUD。
struct H264Emit {
    acc: Vec<u8>,
    has_vcl: bool,
    has_idr: bool,
    pts: i64,
    sent: u64,
    config_sent: bool,
    config_dirty: bool,
}

#[allow(clippy::too_many_arguments)]
fn h264_emit(
    st: &mut H264Emit,
    sps: &[u8],
    pps: &[u8],
    out: &Arc<Mutex<TcpStream>>,
    alive: &Arc<AtomicBool>,
    app: &Option<AppHandle>,
    w: i32,
    h: i32,
) {
    if !st.has_vcl {
        return;
    }
    if (!st.config_sent || st.config_dirty) && !sps.is_empty() && !pps.is_empty() {
        let cfg = Writer::new()
            .i32(proto::CODEC_AVC)
            .i32(w)
            .i32(h)
            .i32(0)
            .bytes(sps)
            .bytes(pps)
            .done();
        let ok = match out.lock() {
            Ok(mut o) => proto::write_frame(&mut *o, proto::T_VIDEO_CONFIG, &cfg).is_ok(),
            Err(_) => false,
        };
        if !ok {
            alive.store(false, Ordering::Relaxed);
            return;
        }
        st.config_sent = true;
        st.config_dirty = false;
        if let Some(a) = app {
            let _ = a.emit(
                "vanta:log",
                serde_json::json!({ "msg": format!("视频流已就绪: H.264 {w}x{h} (SPS {}B / PPS {}B)", sps.len(), pps.len()) }),
            );
        }
    }
    if !st.config_sent {
        // 还没有 SPS/PPS，丢掉这帧免得拼坏下一个 AU
        st.acc.clear();
        st.has_vcl = false;
        st.has_idr = false;
        return;
    }
    let key = st.has_idr;
    let data = Writer::new()
        .i64(st.pts)
        .i32(if key { 1 } else { 0 })
        .bytes(&st.acc)
        .done();
    st.pts += 33_333;
    let ok = match out.lock() {
        Ok(mut o) => proto::write_frame(&mut *o, proto::T_VIDEO_DATA, &data).is_ok(),
        Err(_) => false,
    };
    if !ok {
        alive.store(false, Ordering::Relaxed);
        return;
    }
    st.sent += 1;
    FRAMES.fetch_add(1, Ordering::Relaxed);
    BYTES.fetch_add(st.acc.len() as u32 + 24, Ordering::Relaxed);
    if st.sent <= 3 || st.sent % 120 == 0 {
        println!("[serve] 已推 H.264 #{} au={}B key={}", st.sent, st.acc.len(), key);
        let _ = std::io::Write::flush(&mut std::io::stdout());
        if let Some(a) = app {
            let _ = a.emit(
                "vanta:log",
                serde_json::json!({ "msg": format!("已推 H.264 #{} {}KB", st.sent, st.acc.len() / 1024) }),
            );
        }
    }
    st.acc.clear();
    st.has_vcl = false;
    st.has_idr = false;
}

/// 从 ffmpeg 的 Annex-B 输出里按 AUD 拼出访问单元并下发，返回已推帧数。
fn read_h264(
    mut src: impl Read,
    out: Arc<Mutex<TcpStream>>,
    alive: Arc<AtomicBool>,
    app: Option<AppHandle>,
    w: i32,
    h: i32,
) -> u64 {
    let mut buf = vec![0u8; 128 * 1024];
    let mut pending: Vec<u8> = Vec::new();
    let mut sps: Vec<u8> = Vec::new();
    let mut pps: Vec<u8> = Vec::new();
    let mut st = H264Emit {
        acc: Vec::with_capacity(512 * 1024),
        has_vcl: false,
        has_idr: false,
        pts: 0,
        sent: 0,
        config_sent: false,
        config_dirty: false,
    };
    while alive.load(Ordering::Relaxed) {
        let n = match src.read(&mut buf) {
            Ok(0) => {
                println!("[serve] h264 管道 EOF（已推 {} 帧）", st.sent);
                let _ = std::io::Write::flush(&mut std::io::stdout());
                break;
            }
            Err(e) => {
                println!("[serve] h264 读取错误: {e}");
                let _ = std::io::Write::flush(&mut std::io::stdout());
                break;
            }
            Ok(n) => n,
        };
        pending.extend_from_slice(&buf[..n]);
        loop {
            let start = match find_start_code(&pending, 0) {
                Some(s) => s,
                None => break,
            };
            let next = match find_start_code(&pending, start + 3) {
                Some(nx) => nx,
                None => break,
            };
            let cl = code_len(&pending[start..]);
            let nal = pending[start + cl..next].to_vec();
            pending.drain(..next);
            if nal.is_empty() {
                continue;
            }
            let nal_type = nal[0] & 0x1F;
            if nal_type == 9 {
                // AUD：上一个访问单元结束
                h264_emit(&mut st, &sps, &pps, &out, &alive, &app, w, h);
                if !alive.load(Ordering::Relaxed) {
                    break;
                }
                continue;
            }
            let mut full = Vec::with_capacity(4 + nal.len());
            full.extend_from_slice(&prefix());
            full.extend_from_slice(&nal);
            match nal_type {
                7 => {
                    if sps.as_slice() != full.as_slice() {
                        sps = full.clone();
                        st.config_dirty = true;
                    }
                }
                8 => {
                    if pps.as_slice() != full.as_slice() {
                        pps = full.clone();
                        st.config_dirty = true;
                    }
                }
                1 | 5 => {
                    st.has_vcl = true;
                    if nal_type == 5 {
                        st.has_idr = true;
                    }
                }
                _ => {}
            }
            st.acc.extend_from_slice(&full);
            if st.acc.len() > 8 * 1024 * 1024 {
                // 防止异常流把内存撑爆
                st.acc.clear();
                st.has_vcl = false;
                st.has_idr = false;
            }
        }
    }
    h264_emit(&mut st, &sps, &pps, &out, &alive, &app, w, h);
    st.sent
}

fn prefix() -> [u8; 4] {
    [0, 0, 0, 1]
}

fn code_len(b: &[u8]) -> usize {
    if b.len() >= 4 && b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 1 {
        4
    } else if b.len() >= 3 && b[0] == 0 && b[1] == 0 && b[2] == 1 {
        3
    } else {
        4
    }
}

fn find_start_code(b: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i + 3 <= b.len() {
        if b[i] == 0 && b[i + 1] == 0 && (b[i + 2] == 1 || (i + 3 < b.len() && b[i + 2] == 0 && b[i + 3] == 1)) {
            return Some(i);
        }
        i += 1;
    }
    None
}

fn host_name() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "VANTA-PC".into())
}

fn screen_size() -> (i32, i32) {
    #[cfg(windows)]
    unsafe {
        let w = GetSystemMetrics(0);
        let h = GetSystemMetrics(1);
        if w > 0 && h > 0 {
            return (w, h);
        }
    }
    (1920, 1080)
}

fn read_clipboard() -> Option<String> {
    #[cfg(windows)]
    {
        arboard_get()
    }
    #[cfg(not(windows))]
    {
        None
    }
}

fn write_clipboard(text: &str) -> bool {
    #[cfg(windows)]
    {
        arboard_set(text)
    }
    #[cfg(not(windows))]
    {
        let _ = text;
        false
    }
}

/* --------------------------- 键鼠注入（Windows） --------------------------- */

#[cfg(windows)]
pub mod inject {
    #[link(name = "user32")]
    extern "system" {
        pub fn mouse_event(flags: u32, dx: i32, dy: i32, data: u32, extra: usize);
        pub fn keybd_event(vk: u8, scan: u8, flags: u32, extra: usize);
        pub fn VkKeyScanW(ch: u16) -> i16;
    }

    const MOVE: u32 = 0x0001;
    const ABSOLUTE: u32 = 0x8000;
    const LEFT_DOWN: u32 = 0x0002;
    const LEFT_UP: u32 = 0x0004;
    const KEY_UP: u32 = 0x0002;

    pub fn mouse_to(x: f32, y: f32, w: i32, h: i32) {
        let w = w.max(1) as f32;
        let h = h.max(1) as f32;
        let nx = ((x / w) * 65535.0) as i32;
        let ny = ((y / h) * 65535.0) as i32;
        unsafe {
            mouse_event(MOVE | ABSOLUTE, nx, ny, 0, 0);
            mouse_event(LEFT_DOWN, 0, 0, 0, 0);
        }
    }

    pub fn mouse_up() {
        unsafe { mouse_event(LEFT_UP, 0, 0, 0, 0) };
    }

    /// 安卓键码 → Windows 按键：返回键=Esc，主页=Win，多任务=Alt+Tab
    pub fn android_key(code: i32, down: bool) {
        let flags = if down { 0 } else { KEY_UP };
        unsafe {
            match code {
                4 => keybd_event(0x1B, 0, flags, 0),           // Esc
                3 => keybd_event(0x5B, 0, flags, 0),           // Win
                187 | 188 => {
                    if down {
                        keybd_event(0x12, 0, 0, 0);            // Alt
                        keybd_event(0x09, 0, 0, 0);            // Tab
                        keybd_event(0x09, 0, KEY_UP, 0);
                        keybd_event(0x12, 0, KEY_UP, 0);
                    }
                }
                _ => {}
            }
        }
    }

    pub fn typing(text: &str) {
        for ch in text.chars() {
            let code = ch as u16;
            let scan = unsafe { VkKeyScanW(code) };
            if scan < 0 {
                continue;
            }
            let vk = (scan & 0xFF) as u8;
            let shift = ((scan >> 8) & 0xFF) as u8 & 1 == 1;
            unsafe {
                if shift {
                    keybd_event(0xA0, 0, 0, 0); // Shift down
                }
                keybd_event(vk, 0, 0, 0);
                keybd_event(vk, 0, KEY_UP, 0);
                if shift {
                    keybd_event(0xA0, 0, KEY_UP, 0);
                }
            }
        }
    }
}

#[cfg(not(windows))]
pub mod inject {
    pub fn mouse_to(_x: f32, _y: f32, _w: i32, _h: i32) {}
    pub fn mouse_up() {}
    pub fn android_key(_code: i32, _down: bool) {}
    pub fn typing(_text: &str) {}
}

#[cfg(windows)]
#[link(name = "user32")]
extern "system" {
    fn GetSystemMetrics(index: i32) -> i32;
}

#[cfg(windows)]
fn arboard_get() -> Option<String> {
    // 用 PowerShell 读剪贴板，避免引入额外依赖
    let out = Command::new("powershell")
        .args(["-NoProfile", "-Command", "Get-Clipboard -Raw"])
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .output()
        .ok()?;
    Some(String::from_utf8_lossy(&out.stdout).trim_end().to_string())
}

#[cfg(windows)]
fn arboard_set(text: &str) -> bool {
    let escaped = text.replace('\'', "''");
    Command::new("powershell")
        .args([
            "-NoProfile",
            "-Command",
            &format!("Set-Clipboard -Value '{escaped}'"),
        ])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    /// 用录好的 gdigrab/x264 样本（out/cap_test.h264，含 AUD 与多 slice 帧）
    /// 验证 read_h264 按 AUD 切 AU、先发 T_VIDEO_CONFIG 再发 T_VIDEO_DATA。
    #[test]
    fn read_h264_splits_access_units_by_aud() {
        let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../out/cap_test.h264");
        let data = match std::fs::read(path) {
            Ok(d) => d,
            Err(_) => return,
        };
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let reader_thread = std::thread::spawn(move || {
            let (mut s, _) = listener.accept().unwrap();
            s.set_read_timeout(Some(Duration::from_millis(800))).ok();
            let mut configs = 0usize;
            let mut frames = 0usize;
            let mut keys = 0usize;
            let mut sizes: Vec<usize> = Vec::new();
            while let Ok(f) = proto::read_frame(&mut s) {
                match f.kind {
                    proto::T_VIDEO_CONFIG => {
                        let mut r = Reader::new(&f.data);
                        let codec = r.i32();
                        assert_eq!(codec, proto::CODEC_AVC);
                        let _w = r.i32();
                        let _h = r.i32();
                        let _rot = r.i32();
                        let sps = r.bytes();
                        let pps = r.bytes();
                        assert!(sps.starts_with(&[0, 0, 0, 1]), "SPS 需带起始码");
                        assert!(pps.starts_with(&[0, 0, 0, 1]), "PPS 需带起始码");
                        configs += 1;
                    }
                    proto::T_VIDEO_DATA => {
                        let mut r = Reader::new(&f.data);
                        let _pts = r.i64();
                        let key = r.i32();
                        let au = r.bytes();
                        assert!(au.starts_with(&[0, 0, 0, 1]));
                        frames += 1;
                        if key != 0 {
                            keys += 1;
                        }
                        sizes.push(au.len());
                    }
                    _ => {}
                }
            }
            (configs, frames, keys, sizes)
        });

        let stream = TcpStream::connect(addr).unwrap();
        stream.set_nodelay(true).ok();
        let out = Arc::new(Mutex::new(stream));
        let alive = Arc::new(AtomicBool::new(true));
        let sent = read_h264(Cursor::new(data), out.clone(), alive, None, 1920, 1080);
        drop(out);
        let (configs, frames, keys, sizes) = reader_thread.join().unwrap();
        assert_eq!(sent as usize, frames);
        assert_eq!(configs, 1, "一批样本只应发一次配置");
        assert!(frames >= 30, "2 秒 30fps 样本至少应有 30 帧 AU，实际 {frames}");
        assert!(keys >= 1, "应有 IDR 关键帧");
        assert!(sizes.iter().all(|&n| n > 0 && n < 4 * 1024 * 1024));
        eprintln!("read_h264 ok: configs={configs} frames={frames} keys={keys} avg_au={}", sizes.iter().sum::<usize>() / sizes.len());
    }
}
