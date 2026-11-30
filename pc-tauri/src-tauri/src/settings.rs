//! 桌面端设置：`%APPDATA%\VANTA\settings.json`
//!
//! 都是真实生效的项——开机自启写注册表 Run 键、阻止休眠调 SetThreadExecutionState、
//! 固定识别码影响被控服务、剪贴板/输入开关直接门控命令。

use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::process::Command;

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Settings {
    /// 开机自动启动（HKCU Run 键）
    pub auto_start: bool,
    /// 启动应用时自动开启被控服务
    pub auto_host: bool,
    /// 被控服务运行期间阻止电脑休眠
    pub prevent_sleep: bool,
    /// 使用固定识别码（而不是每次随机）
    pub fixed_pin: bool,
    pub custom_pin: String,
    /// 允许控制端读写本机剪贴板
    pub allow_clipboard: bool,
    /// 允许控制端发送按键与文字
    pub allow_input: bool,
    /// 会话内快捷键（Ctrl+Alt+数字切画质、Ctrl+Alt+D 断开）
    pub hotkeys: bool,
    /// 文字整段发送（关掉则逐字发送，兼容个别输入框）
    pub text_whole: bool,
    /// 被控端监听端口
    pub host_port: u16,
    /// 默认中继服务器（留空则用手填或环境变量）
    pub relay_host: String,
    pub relay_port: u16,
    pub relay_tls: bool,
    /// 默认画质低/标准/高
    pub quality: String,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            auto_start: false,
            auto_host: false,
            prevent_sleep: true,
            fixed_pin: false,
            custom_pin: String::new(),
            allow_clipboard: true,
            allow_input: true,
            hotkeys: true,
            text_whole: false,
            host_port: 9200,
            relay_host: String::new(),
            relay_port: 9000,
            relay_tls: true,
            quality: "std".to_string(),
        }
    }
}

pub fn path() -> PathBuf {
    let base = std::env::var("APPDATA").unwrap_or_else(|_| ".".to_string());
    PathBuf::from(base).join("VANTA").join("settings.json")
}

pub fn load() -> Settings {
    match std::fs::read_to_string(path()) {
        Ok(text) => serde_json::from_str(&text).unwrap_or_default(),
        Err(_) => Settings::default(),
    }
}

pub fn save(s: &Settings) -> Result<(), String> {
    let p = path();
    if let Some(dir) = p.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(s).map_err(|e| e.to_string())?;
    std::fs::write(&p, text).map_err(|e| e.to_string())?;
    apply_auto_start(s.auto_start)?;
    Ok(())
}

/* --------------------------- 开机自启（注册表） --------------------------- */

fn run_hidden(program: &str, args: &[&str]) -> Result<String, String> {
    let mut cmd = Command::new(program);
    cmd.args(args);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
    }
    let out = cmd.output().map_err(|e| e.to_string())?;
    Ok(String::from_utf8_lossy(&out.stdout).to_string())
}

const RUN_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
const RUN_NAME: &str = "VANTA";

/// 注册表里是否已有开机自启项（以实际状态为准，不信文件）
pub fn auto_start_enabled() -> bool {
    match run_hidden("reg", &["query", RUN_KEY, "/v", RUN_NAME]) {
        Ok(out) => out.contains(RUN_NAME),
        Err(_) => false,
    }
}

fn apply_auto_start(on: bool) -> Result<(), String> {
    if on {
        let exe = std::env::current_exe().map_err(|e| e.to_string())?;
        let value = format!("\"{}\"", exe.display());
        run_hidden(
            "reg",
            &["add", RUN_KEY, "/v", RUN_NAME, "/t", "REG_SZ", "/d", &value, "/f"],
        )?;
    } else if auto_start_enabled() {
        run_hidden("reg", &["delete", RUN_KEY, "/v", RUN_NAME, "/f"])?;
    }
    Ok(())
}

/* --------------------------- 阻止休眠 --------------------------- */

#[cfg(windows)]
mod sleep {
    extern "system" {
        pub fn SetThreadExecutionState(flags: u32) -> u32;
    }
    pub const ES_CONTINUOUS: u32 = 0x8000_0000;
    pub const ES_SYSTEM_REQUIRED: u32 = 0x0000_0001;
    pub const ES_DISPLAY_REQUIRED: u32 = 0x0000_0002;

    pub fn keep_awake(on: bool) {
        let flags = if on {
            ES_CONTINUOUS | ES_SYSTEM_REQUIRED
        } else {
            ES_CONTINUOUS
        };
        unsafe { SetThreadExecutionState(flags) };
    }
}

/// 后台线程：被控服务在跑且设置开着时，周期性声明「系统忙」，挡住自动休眠。
pub fn spawn_sleep_keeper(host: std::sync::Arc<std::sync::Mutex<crate::host::Host>>) {
    std::thread::spawn(move || loop {
        let s = load();
        let running = host.lock().map(|h| h.is_running()).unwrap_or(false);
        #[cfg(windows)]
        sleep::keep_awake(s.prevent_sleep && running);
        let _ = running;
        std::thread::sleep(std::time::Duration::from_secs(20));
    });
}

/// 退出前务必解掉，否则会一直「系统忙」
pub fn release_sleep() {
    #[cfg(windows)]
    sleep::keep_awake(false);
}

/* --------------------------- 固定识别码 --------------------------- */

pub fn sanitize_pin(pin: &str) -> String {
    pin.chars().filter(|c| c.is_ascii_digit()).take(6).collect()
}

/// 启动被控服务时用哪个 PIN：优先固定识别码（合法 6 位数字），否则返回 None 让 host 随机生成
pub fn pin_for_host(s: &Settings) -> Option<String> {
    if !s.fixed_pin {
        return None;
    }
    let p = sanitize_pin(&s.custom_pin);
    if p.len() == 6 {
        Some(p)
    } else {
        None
    }
}
