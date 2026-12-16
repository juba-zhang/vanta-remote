//! ffmpeg 解码：把被控端推来的 H.264/H.265（Annex-B）转成 JPEG 帧。
//!
//! 参数与 Java 桌面端踩过坑后的版本一致——**不能**带 `-fflags nobuffer` /
//! `-flags low_delay`，那两组参数在 ffmpeg 9.x 下只解第一帧；
//! 低延迟用 `-probesize 32 -analyzeduration 0` + `-fps_mode passthrough`。
//! 另外解码器必须 `-threads 1`（输入侧选项）：默认按核数开帧级线程，
//! 实测 1080p30 平均多出约 480ms 延迟（p50 ≈ 500ms），`-threads 1` 后
//! p50 ≈ 2ms、单核仍能解 350fps，绰绰有余。

use std::io::{Read, Write};
use std::path::PathBuf;
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;

pub struct Decoder {
    child: Option<Child>,
    stdin: Option<ChildStdin>,
    running: Arc<AtomicBool>,
    codec: String,
    path: PathBuf,
    frames: Arc<AtomicU64>,
    width: i32,
    height: i32,
}

impl Decoder {
    pub fn new(path: PathBuf) -> Self {
        Self {
            child: None,
            stdin: None,
            running: Arc::new(AtomicBool::new(false)),
            codec: "h264".into(),
            path,
            frames: Arc::new(AtomicU64::new(0)),
            width: 0,
            height: 0,
        }
    }

    pub fn frames(&self) -> u64 {
        self.frames.load(Ordering::Relaxed)
    }

    pub fn is_running(&self) -> bool {
        self.running.load(Ordering::Relaxed)
    }

    pub fn set_size(&mut self, w: i32, h: i32) {
        if w > 0 && h > 0 {
            self.width = w;
            self.height = h;
        }
    }

    /// 启动解码子进程；`sink(jpeg_bytes)` 会在读线程里被调用。
    pub fn start<F>(&mut self, codec: &str, sink: F) -> bool
    where
        F: Fn(Vec<u8>) + Send + 'static,
    {
        self.stop();
        self.codec = codec.to_string();
        let major = ffmpeg_major(&self.path);
        let mut cmd = Command::new(&self.path);
        cmd.args(["-hide_banner", "-loglevel", "error"])
            .args(["-probesize", "32", "-analyzeduration", "0"])
            .args(["-threads", "1"])
            .arg("-f")
            .arg(codec)
            .args(["-i", "pipe:0"])
            .args(["-f", "image2pipe", "-c:v", "mjpeg", "-q:v", "6"])
            .args(["-pix_fmt", "yuvj420p"]);
        if major >= 5 {
            cmd.args(["-fps_mode", "passthrough"]);
        }
        cmd.arg("pipe:1")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(_) => return false,
        };
        let stdin = child.stdin.take();
        let stdout = child.stdout.take();
        if let Some(err) = child.stderr.take() {
            std::thread::spawn(move || {
                let mut buf = [0u8; 4096];
                let mut r = std::io::BufReader::new(err);
                loop {
                    match r.read(&mut buf) {
                        Ok(0) | Err(_) => break,
                        Ok(n) => {
                            let _ = String::from_utf8_lossy(&buf[..n]).to_string();
                        }
                    }
                }
            });
        }

        self.running.store(true, Ordering::Relaxed);
        self.stdin = stdin;
        self.child = Some(child);

        if let Some(out) = stdout {
            let running = self.running.clone();
            let frames = self.frames.clone();
            std::thread::spawn(move || {
                read_jpegs(out, running, frames, sink);
            });
        }
        true
    }

    pub fn feed(&mut self, data: &[u8]) {
        if !self.is_running() || data.is_empty() {
            return;
        }
        if let Some(si) = self.stdin.as_mut() {
            if si.write_all(data).and_then(|_| si.flush()).is_err() {
                self.running.store(false, Ordering::Relaxed);
            }
        }
    }

    pub fn stop(&mut self) {
        self.running.store(false, Ordering::Relaxed);
        self.stdin = None;
        if let Some(mut c) = self.child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
    }
}

impl Drop for Decoder {
    fn drop(&mut self) {
        self.stop();
    }
}

/// 从 ffmpeg 的 stdout 里按 SOI/EOI 切出 JPEG 帧。
fn read_jpegs<R: Read, F: Fn(Vec<u8>)>(mut out: R, running: Arc<AtomicBool>, frames: Arc<AtomicU64>, sink: F) {
    let mut buf = vec![0u8; 64 * 1024];
    let mut frame: Vec<u8> = Vec::with_capacity(256 * 1024);
    let mut in_frame = false;
    let mut prev_ff = false;
    while running.load(Ordering::Relaxed) {
        let n = match out.read(&mut buf) {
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
                let n = frames.fetch_add(1, Ordering::Relaxed) + 1;
                if std::env::var("VANTA_DEBUG").is_ok() && (n <= 5 || n % 30 == 0) {
                    eprintln!("[dbg] ffmpeg 解出帧 #{} {}B", n, frame.len());
                }
                sink(std::mem::take(&mut frame));
                frame = Vec::with_capacity(256 * 1024);
                in_frame = false;
            }
            prev_ff = b == 0xFF;
            if frame.len() > 8 * 1024 * 1024 {
                frame.clear();
                in_frame = false;
            }
        }
    }
    running.store(false, Ordering::Relaxed);
}

/// 解析 ffmpeg 主版本号（-fps_mode 需要 5.1+）。
fn ffmpeg_major(exe: &PathBuf) -> u32 {
    let out = Command::new(exe).arg("-version").output();
    if let Ok(o) = out {
        let text = String::from_utf8_lossy(&o.stdout);
        if let Some(idx) = text.find("version ") {
            let rest = &text[idx + 8..];
            let num: String = rest.chars().take_while(|c| c.is_ascii_digit()).collect();
            return num.parse().unwrap_or(99);
        }
    }
    99
}

/// 找一个可用的 ffmpeg：显式环境变量 → 程序目录 → 程序目录/app → tools\ffmpeg → PATH。
pub fn find_ffmpeg() -> Option<PathBuf> {
    if let Ok(p) = std::env::var("VANTA_FFMPEG") {
        let pb = PathBuf::from(p);
        if pb.is_file() {
            return Some(pb);
        }
    }
    let name = if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" };
    let mut candidates: Vec<PathBuf> = Vec::new();
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            candidates.push(dir.join(name));
            candidates.push(dir.join("app").join(name));
            candidates.push(dir.join("tools").join("ffmpeg").join(name));
            candidates.push(dir.join("tools").join("ffmpeg").join("bin").join(name));
        }
    }
    if let Ok(cwd) = std::env::current_dir() {
        candidates.push(cwd.join(name));
        candidates.push(cwd.join("tools").join("ffmpeg").join("bin").join(name));
        candidates.push(cwd.join("..").join("tools").join("ffmpeg").join("bin").join(name));
    }
    for c in candidates {
        if c.is_file() {
            return Some(c);
        }
    }
    // PATH
    if let Ok(paths) = std::env::var("PATH") {
        for dir in std::env::split_paths(&paths) {
            let p = dir.join(name);
            if p.is_file() {
                return Some(p);
            }
        }
    }
    None
}
