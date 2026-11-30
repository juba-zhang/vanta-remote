//! VANTA 桌面端 Tauri 版入口。
//!
//! 第一阶段：局域网直连 + JPEG 帧直传（被控端本来就支持 JPEG 模式），
//! 界面用 Web 技术还原网易 UU 远程的风格。

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod ffmpeg;
mod host;
mod link;
mod proto;
mod relay;
mod session;

use session::Session;
use std::sync::{Arc, Mutex};
use tauri::{Emitter, Manager, State};

struct AppState {
    session: Arc<Mutex<Session>>,
    host: Arc<Mutex<host::Host>>,
}

#[tauri::command]
fn vanta_version() -> String {
    format!("{} · Tauri", env!("CARGO_PKG_VERSION"))
}

#[tauri::command]
fn connect(
    app: tauri::AppHandle,
    state: State<'_, AppState>,
    host: String,
    port: u16,
    pin: String,
    relay: bool,
    device_code: String,
    tls: bool,
) -> Result<(), String> {
    let mut s = state.session.lock().map_err(|e| e.to_string())?;
    s.connect(app, host, port, pin, relay, device_code, tls)
}

#[tauri::command]
fn disconnect(state: State<'_, AppState>, reason: String) -> Result<(), String> {
    let mut s = state.session.lock().map_err(|e| e.to_string())?;
    s.disconnect(reason);
    Ok(())
}

#[tauri::command]
fn send_touch(state: State<'_, AppState>, x: i32, y: i32, action: u8) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_touch(x, y, action)
}

#[tauri::command]
fn send_key(state: State<'_, AppState>, code: i32) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_key(code)
}

#[tauri::command]
fn send_text(state: State<'_, AppState>, text: String) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_text(&text)
}

#[tauri::command]
fn set_quality(state: State<'_, AppState>, bitrate: i32, drop: i32) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_quality(bitrate, drop)
}

#[tauri::command]
fn set_codec(state: State<'_, AppState>, codec: i32) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_codec(codec)
}

#[tauri::command]
fn set_audio(state: State<'_, AppState>, on: bool) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_audio(on)
}

/// 前端轮询：帧序号变了就拉一次二进制
#[tauri::command]
fn frame_seq(state: State<'_, AppState>) -> u64 {
    state.session.lock().map(|s| s.frame_seq()).unwrap_or(0)
}

#[tauri::command]
fn frame_dims(state: State<'_, AppState>) -> (i32, i32) {
    state.session.lock().map(|s| s.frame_dims()).unwrap_or((1600, 900))
}

#[tauri::command]
fn frame_data(state: State<'_, AppState>) -> tauri::ipc::Response {
    let bytes = state.session.lock().map(|s| s.frame_bytes()).unwrap_or_default();
    tauri::ipc::Response::new(bytes)
}

#[tauri::command]
fn decode_info(state: State<'_, AppState>) -> serde_json::Value {
    match state.session.lock() {
        Ok(s) => serde_json::json!({
            "ffmpeg": s.ffmpeg_path(),
        }),
        Err(_) => serde_json::json!({ "ffmpeg": null }),
    }
}

#[tauri::command]
fn clip_set(state: State<'_, AppState>, text: String) -> Result<(), String> {
    state.session.lock().map_err(|e| e.to_string())?.clip_set(&text)
}

#[tauri::command]
fn clip_get(state: State<'_, AppState>) -> Result<(), String> {
    state.session.lock().map_err(|e| e.to_string())?.clip_get()
}

#[tauri::command]
fn file_list(state: State<'_, AppState>, path: String) -> Result<(), String> {
    state.session.lock().map_err(|e| e.to_string())?.list_files(&path)
}

#[tauri::command]
fn file_pull(state: State<'_, AppState>, path: String) -> Result<(), String> {
    state.session.lock().map_err(|e| e.to_string())?.pull_file(&path)
}

#[tauri::command]
fn file_push(app: tauri::AppHandle, state: State<'_, AppState>, path: String) -> Result<u64, String> {
    let sess = state.session.clone();
    let handle = app.clone();
    std::thread::spawn(move || {
        let s = sess.lock().unwrap();
        match s.push_file(&path) {
            Ok(n) => {
                let name = std::path::Path::new(&path)
                    .file_name()
                    .map(|x| x.to_string_lossy().to_string())
                    .unwrap_or_default();
                let _ = handle.emit(
                    "vanta:log",
                    serde_json::json!({ "msg": format!("已发送 {name}（{n} 字节）") }),
                );
            }
            Err(e) => {
                let _ = handle.emit(
                    "vanta:log",
                    serde_json::json!({ "msg": format!("发送失败: {e}") }),
                );
            }
        }
    });
    Ok(0)
}

/// 弹系统文件选择框，返回选中的路径
#[tauri::command]
fn pick_file() -> Option<String> {
    rfd::FileDialog::new().pick_file().map(|p| p.display().to_string())
}

/// 开启/关闭本机被控服务，返回当前识别码
#[tauri::command]
fn host_toggle(
    app: tauri::AppHandle,
    state: State<'_, AppState>,
    on: bool,
) -> Result<String, String> {
    let mut h = state.host.lock().map_err(|e| e.to_string())?;
    if on {
        let pin = h.start(Some(app.clone()))?;
        let _ = app.emit(
            "vanta:log",
            serde_json::json!({ "msg": format!("被控服务已启动，识别码 {pin}") }),
        );
        let _ = app.emit(
            "vanta:host",
            serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
        );
        Ok(pin)
    } else {
        h.stop();
        let _ = app.emit(
            "vanta:host",
            serde_json::json!({ "state": "stopped", "pin": "", "seconds": 0 }),
        );
        Ok(String::new())
    }
}

/// 断开所有控制端（被控中页的按钮）
#[tauri::command]
fn host_disconnect_all(app: tauri::AppHandle, state: State<'_, AppState>) -> Result<(), String> {
    let h = state.host.lock().map_err(|e| e.to_string())?;
    h.disconnect_all();
    let pin = h.pin();
    let _ = app.emit(
        "vanta:host",
        serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
    );
    Ok(())
}

/// 查询被控状态（供 UI 刷新）
#[tauri::command]
fn host_status(state: State<'_, AppState>) -> serde_json::Value {
    match state.host.lock() {
        Ok(h) => serde_json::json!({
            "running": h.is_running(),
            "pin": h.pin(),
            "controlled": h.is_controlled(),
            "seconds": h.controlled_seconds(),
            "device": h.controlled_by(),
        }),
        Err(_) => serde_json::json!({ "running": false, "pin": "", "controlled": false }),
    }
}

#[tauri::command]
fn is_connected(state: State<'_, AppState>) -> bool {
    state.session.lock().map(|s| s.is_connected()).unwrap_or(false)
}

fn main() {
    tauri::Builder::default()
        .manage(AppState {
            session: Arc::new(Mutex::new(Session::new())),
            host: Arc::new(Mutex::new(host::Host::new())),
        })
        .setup(|app| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.show();
            }
            let handle = app.handle().clone();
            std::thread::spawn(move || {
                std::thread::sleep(std::time::Duration::from_millis(400));
                let _ = handle.emit("ui-ready", ());
            });
            // 冒烟测试入口：
            //   VANTA_AUTOCONNECT=host:port:pin               局域网直连
            //   VANTA_AUTOCONNECT=relay:host:port:pin:device[:1]   中继（末尾 1 = TLS）
            if let Ok(spec) = std::env::var("VANTA_AUTOCONNECT") {
                let mut parts: Vec<&str> = spec.split(':').collect();
                let relay_mode = parts.first().map(|p| *p == "relay").unwrap_or(false);
                if relay_mode {
                    parts.remove(0);
                }
                if parts.len() >= 3 {
                    let host = parts[0].to_string();
                    let port: u16 = parts[1].parse().unwrap_or(8899);
                    let pin = parts[2].to_string();
                    let device = parts.get(3).map(|s| s.to_string()).unwrap_or_default();
                    let tls = parts.get(4).map(|s| *s == "1").unwrap_or(relay_mode);
                    let app2 = app.handle().clone();
                    let sess = app.state::<AppState>().session.clone();
                    std::thread::spawn(move || {
                        std::thread::sleep(std::time::Duration::from_millis(1500));
                        if let Ok(mut s) = sess.lock() {
                            let _ = s.connect(app2, host, port, pin, relay_mode, device, tls);
                        }
                    });
                }
            }
            // 自动测试钩子：VANTA_TEST_PUSH=<本地文件> 连上后自动推送
            if let Ok(path) = std::env::var("VANTA_TEST_PUSH") {
                let app3 = app.handle().clone();
                let sess = app.state::<AppState>().session.clone();
                std::thread::spawn(move || {
                    std::thread::sleep(std::time::Duration::from_millis(4000));
                    if let Ok(s) = sess.lock() {
                        match s.push_file(&path) {
                            Ok(n) => {
                                let _ = app3.emit(
                                    "vanta:log",
                                    serde_json::json!({ "msg": format!("[测试] 已推送 {path}（{n} 字节）") }),
                                );
                            }
                            Err(e) => {
                                let _ = app3.emit(
                                    "vanta:log",
                                    serde_json::json!({ "msg": format!("[测试] 推送失败: {e}") }),
                                );
                            }
                        }
                    }
                });
            }
            // 测试钩子：VANTA_TEST_SERVE=1 时启动被控服务并把识别码打到 stdout
            if std::env::var("VANTA_TEST_SERVE").is_ok() {
                let sess = app.state::<AppState>().host.clone();
                let app5 = app.handle().clone();
                std::thread::spawn(move || {
                    std::thread::sleep(std::time::Duration::from_millis(500));
                    if let Ok(mut h) = sess.lock() {
                        match h.start(Some(app5.clone())) {
                            Ok(pin) => {
                                println!("[serve] 被控服务已启动 端口={} PIN={}", h.port(), pin);
                                let _ = std::io::Write::flush(&mut std::io::stdout());
                                let _ = app5.emit(
                                    "vanta:log",
                                    serde_json::json!({ "msg": format!("被控服务已启动，识别码 {pin}") }),
                                );
                                let _ = app5.emit(
                                    "vanta:host",
                                    serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
                                );
                            }
                            Err(e) => println!("[serve] 启动失败: {e}"),
                        }
                    }
                });
            }
            // 测试钩子：VANTA_TEST_HOST=1 时 3 秒后模拟「被控中」
            if std::env::var("VANTA_TEST_HOST").is_ok() {
                let app4 = app.handle().clone();
                std::thread::spawn(move || {
                    std::thread::sleep(std::time::Duration::from_millis(3000));
                    let _ = app4.emit(
                        "vanta:host",
                        serde_json::json!({ "state": "controlled", "pin": "663829", "seconds": 9 }),
                    );
                });
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            vanta_version,
            connect,
            disconnect,
            send_touch,
            send_key,
            send_text,
            set_quality,
            set_codec,
            set_audio,
            frame_seq,
            frame_dims,
            frame_data,
            clip_set,
            clip_get,
            host_toggle,
            host_status,
            host_disconnect_all,
            file_list,
            file_pull,
            file_push,
            pick_file,
            decode_info,
            is_connected
        ])
        .run(tauri::generate_context!())
        .expect("VANTA 启动失败");
}
