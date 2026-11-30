// 诊断示例：从本进程用管道拉 ffmpeg 的 gdigrab 输出，看能否读到码流。
// 用法：cargo run --example captest [秒数]

use std::io::Read;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

fn main() {
    let secs: u64 = std::env::args()
        .nth(1)
        .and_then(|s| s.parse().ok())
        .unwrap_or(3);
    let ff = std::env::var("VANTA_FFMPEG").unwrap_or_else(|_| {
        r"D:\deepseek\Feiyu\tools\ffmpeg\bin\ffmpeg.exe".to_string()
    });
    let mut cmd = Command::new(&ff);
    cmd.args(["-hide_banner", "-loglevel", "error"])
        .args(["-f", "gdigrab", "-framerate", "15", "-i", "desktop"])
        .args(["-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency"])
        .args(["-pix_fmt", "yuv420p", "-g", "30"])
        .args(["-b:v", "4000000"])
        .args(["-f", "h264", "pipe:1"])
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .stdin(Stdio::null());
    let mut child = cmd.spawn().expect("spawn 失败");
    println!("[captest] ffmpeg pid={:?}", child.id());
    let mut out = child.stdout.take().unwrap();
    if let Some(mut err) = child.stderr.take() {
        std::thread::spawn(move || {
            let mut buf = [0u8; 1024];
            loop {
                match err.read(&mut buf) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => println!("[captest] stderr: {}", String::from_utf8_lossy(&buf[..n]).trim()),
                }
            }
        });
    }
    let start = Instant::now();
    let mut total = 0usize;
    let mut buf = vec![0u8; 64 * 1024];
    while start.elapsed() < Duration::from_secs(secs) {
        match out.read(&mut buf) {
            Ok(0) => {
                println!("[captest] EOF");
                break;
            }
            Ok(n) => {
                total += n;
                if total <= 200_000 || total % 1_000_000 < n {
                    println!("[captest] 累计 {total} 字节");
                }
            }
            Err(e) => {
                println!("[captest] 读错误: {e}");
                break;
            }
        }
    }
    println!("[captest] 结束，共 {total} 字节");
    // —— 顺带验证 NAL 解析：重新采集 2 秒并打印前若干个 NAL
    println!("[captest] === 解析验证 ===");
    let mut cmd2 = Command::new(&ff);
    cmd2.args(["-hide_banner", "-loglevel", "error"])
        .args(["-f", "gdigrab", "-framerate", "15", "-i", "desktop"])
        .args(["-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency"])
        .args(["-pix_fmt", "yuv420p", "-g", "30"])
        .args(["-b:v", "4000000", "-t", "2"])
        .args(["-f", "h264", "pipe:1"])
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .stdin(Stdio::null());
    let mut c2 = cmd2.spawn().expect("spawn2");
    let mut o2 = c2.stdout.take().unwrap();
    let mut data = Vec::new();
    let _ = o2.read_to_end(&mut data);
    let _ = c2.wait();
    println!("[captest] 采集 {} 字节", data.len());
    let mut i = 0usize;
    let mut shown = 0;
    while i + 4 < data.len() && shown < 14 {
        // 找起始码
        let mut sc = None;
        let mut j = i;
        while j + 3 < data.len() {
            if data[j] == 0 && data[j + 1] == 0 && (data[j + 2] == 1 || (data[j + 2] == 0 && data[j + 3] == 1)) {
                sc = Some(j);
                break;
            }
            j += 1;
        }
        let start = match sc { Some(s) => s, None => break };
        let mut k = start;
        while k + 3 < data.len() {
            if data[k] == 0 && data[k + 1] == 0 && (data[k + 2] == 1 || (data[k + 2] == 0 && data[k + 3] == 1)) && k > start {
                break;
            }
            k += 1;
        }
        let hdr = if data[start + 2] == 1 { 3 } else { 4 };
        let nal = &data[start + hdr..k];
        if !nal.is_empty() {
            let t = nal[0] & 0x1F;
            println!("[captest] NAL type={t} len={} at {start}", nal.len());
            shown += 1;
        }
        i = k;
    }
    let _ = child.kill();
    let _ = child.wait();
}
