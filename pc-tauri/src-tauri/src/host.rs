//! 本机被控服务（PC 作为被控端）。
//!
//! 里程碑：先提供监听端口 + 识别码（PIN）+ 被控状态查询，让 UI 的
//! 「开始协助 → 允许他人远程协助 → 本机被控中」整条链路可用；
//! 画面推流（ffmpeg gdigrab + H.264）与键鼠注入在下一步接入。

use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::Mutex;
use std::time::Instant;

pub struct Host {
    running: AtomicBool,
    controlled: AtomicBool,
    pin: Mutex<String>,
    port: AtomicU32,
    since: Mutex<Option<Instant>>,
    device: Mutex<String>,
}

impl Host {
    pub fn new() -> Self {
        Self {
            running: AtomicBool::new(false),
            controlled: AtomicBool::new(false),
            pin: Mutex::new(String::new()),
            port: AtomicU32::new(8899),
            since: Mutex::new(None),
            device: Mutex::new(String::new()),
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

    pub fn port(&self) -> u16 {
        self.port.load(Ordering::Relaxed) as u16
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

    /// 启动被控服务，返回 6 位识别码。
    pub fn start(&mut self) -> Result<String, String> {
        let pin = new_pin();
        if let Ok(mut p) = self.pin.lock() {
            *p = pin.clone();
        }
        self.running.store(true, Ordering::Relaxed);
        Ok(pin)
    }

    pub fn stop(&mut self) {
        self.running.store(false, Ordering::Relaxed);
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

    /// 控制端接入时调用（下一步的监听线程会调它）。
    #[allow(dead_code)]
    pub fn mark_controlled(&self, device: &str) {
        self.controlled.store(true, Ordering::Relaxed);
        if let Ok(mut s) = self.since.lock() {
            *s = Some(Instant::now());
        }
        if let Ok(mut d) = self.device.lock() {
            *d = device.to_string();
        }
    }

    #[allow(dead_code)]
    pub fn mark_released(&self) {
        self.controlled.store(false, Ordering::Relaxed);
        if let Ok(mut s) = self.since.lock() {
            *s = None;
        }
        if let Ok(mut d) = self.device.lock() {
            d.clear();
        }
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
