//! 内置账号服务：随安装包一起带的 `vanta-account.jar` + 精简 JRE，本地起一个账号服务进程。
//!
//! 安装包里 `resources/account/` 下有两样东西：
//!   - `vanta-account.jar`（账号服务本体）
//!   - `jre/bin/java.exe`（jlink 出来的精简运行时，用户机器不用装 Java）
//!
//! 数据与日志落在 `%APPDATA%\VANTA\account\`。

use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use tauri::{AppHandle, Manager};

pub const DEFAULT_PORT: u16 = 9100;

pub struct AcctServer {
    child: Mutex<Option<Child>>,
    port: Mutex<u16>,
    log_path: Mutex<String>,
}

impl AcctServer {
    pub fn new() -> Self {
        AcctServer {
            child: Mutex::new(None),
            port: Mutex::new(DEFAULT_PORT),
            log_path: Mutex::new(String::new()),
        }
    }

    fn data_dir() -> PathBuf {
        let base = std::env::var("APPDATA").unwrap_or_else(|_| ".".to_string());
        PathBuf::from(base).join("VANTA").join("account")
    }

    /// 安装目录下的资源目录（`account/jre/bin/java.exe` 就相对它）
    fn resource_account_dir(app: &AppHandle) -> PathBuf {
        let mut candidates: Vec<PathBuf> = Vec::new();
        if let Ok(dir) = app.path().resource_dir() {
            candidates.push(dir.join("account"));
        }
        // 开发时直接跑 target\debug\vanta-desktop.exe，资源还在 src-tauri\resources\account
        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                candidates.push(dir.join("resources").join("account"));
                candidates.push(dir.join("account"));
            }
        }
        candidates.push(
            PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("resources")
                .join("account"),
        );
        for c in &candidates {
            if c.join("vanta-account.jar").exists() {
                return c.clone();
            }
        }
        candidates.remove(0)
    }

    fn find_java(account_dir: &PathBuf) -> String {
        let bundled = account_dir.join("jre").join("bin").join("java.exe");
        if bundled.exists() {
            return bundled.to_string_lossy().to_string();
        }
        // 没带 JRE 时退回系统 java
        "java".to_string()
    }

    pub fn status(&self) -> serde_json::Value {
        let mut running = false;
        let mut pid = 0u32;
        if let Ok(mut guard) = self.child.lock() {
            if let Some(child) = guard.as_mut() {
                match child.try_wait() {
                    Ok(Some(_)) => {
                        *guard = None; // 进程自己退了
                    }
                    Ok(None) => {
                        running = true;
                        pid = child.id();
                    }
                    Err(_) => {
                        running = true;
                        pid = child.id();
                    }
                }
            }
        }
        let port = self.port.lock().map(|p| *p).unwrap_or(DEFAULT_PORT);
        let log = self.log_path.lock().map(|p| p.clone()).unwrap_or_default();
        serde_json::json!({
            "running": running,
            "pid": pid,
            "port": port,
            "url": format!("http://127.0.0.1:{port}"),
            "dataDir": Self::data_dir().display().to_string(),
            "log": log,
        })
    }

    pub fn start(&self, app: &AppHandle, port: u16) -> Result<serde_json::Value, String> {
        if self.status()["running"].as_bool().unwrap_or(false) {
            return Err("账号服务已经在跑了".into());
        }
        let account_dir = Self::resource_account_dir(app);
        let jar = account_dir.join("vanta-account.jar");
        if !jar.exists() {
            return Err(format!(
                "安装包里没有账号服务：{}（重新安装或运行 tools/bundle-account.ps1）",
                jar.display()
            ));
        }
        let java = Self::find_java(&account_dir);

        let data_dir = Self::data_dir();
        std::fs::create_dir_all(&data_dir).map_err(|e| format!("建数据目录失败: {e}"))?;
        let data = data_dir.join("account.tsv");
        let secret = data_dir.join("account.key");
        let log_path = data_dir.join("server.log");

        let log = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&log_path)
            .map_err(|e| format!("打开日志失败: {e}"))?;
        let log2 = log.try_clone().map_err(|e| e.to_string())?;

        let mut cmd = Command::new(&java);
        cmd.arg("-jar")
            .arg(&jar)
            .arg("--port")
            .arg(port.to_string())
            .arg("--data")
            .arg(&data)
            .arg("--secret")
            .arg(&secret)
            .arg("--hb-ttl")
            .arg("60")
            .stdin(Stdio::null())
            .stdout(Stdio::from(log))
            .stderr(Stdio::from(log2));

        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW，别弹黑框
        }

        let child = cmd.spawn().map_err(|e| {
            format!("启动失败（找不到可用的 Java？{java}）: {e}")
        })?;

        if let Ok(mut guard) = self.child.lock() {
            *guard = Some(child);
        }
        if let Ok(mut p) = self.port.lock() {
            *p = port;
        }
        if let Ok(mut lp) = self.log_path.lock() {
            *lp = log_path.display().to_string();
        }

        // 等一小会儿：端口被占之类的问题会让子进程立刻退出，这时候要跟用户讲清楚
        std::thread::sleep(std::time::Duration::from_millis(700));
        let died = match self.child.lock() {
            Ok(mut guard) => match guard.as_mut() {
                Some(c) => matches!(c.try_wait(), Ok(Some(_))),
                None => true,
            },
            Err(_) => false,
        };
        if died {
            if let Ok(mut guard) = self.child.lock() {
                *guard = None;
            }
            let mut tail_lines: Vec<String> = std::fs::read_to_string(&log_path)
                .unwrap_or_default()
                .lines()
                .rev()
                .take(3)
                .map(|s| s.to_string())
                .collect();
            tail_lines.reverse();
            return Err(format!(
                "账号服务启动后立刻退出（端口 {port} 被占用了？）：{}",
                tail_lines.join(" / ")
            ));
        }
        Ok(self.status())
    }

    pub fn stop(&self) -> Result<serde_json::Value, String> {
        if let Ok(mut guard) = self.child.lock() {
            if let Some(child) = guard.as_mut() {
                let _ = child.kill();
                let _ = child.wait();
            }
            *guard = None;
        }
        Ok(self.status())
    }
}
