//! VANTA 桌面端 Tauri 版入口。
//!
//! 第一阶段：局域网直连 + JPEG 帧直传（被控端本来就支持 JPEG 模式），
//! 界面用 Web 技术还原网易 UU 远程的风格。

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod api;
mod ffmpeg;
mod host;
mod link;
mod proto;
mod relay;
mod session;
mod settings;

use session::Session;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, State};

/// 正在真正退出（托盘菜单 / 确认退出）。为 true 时放行窗口关闭事件
static QUITTING: AtomicBool = AtomicBool::new(false);

/// 从托盘恢复主窗口
fn show_main_window(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

/// 被控端上报状态：device_id 固定，verify_code 由服务端下发，25 秒一次心跳
struct ReportState {
    device_id: String,
    running: Arc<AtomicBool>,
    heartbeat_secs: Arc<AtomicU64>,
    verify_code: Arc<Mutex<String>>,
    last_error: Arc<Mutex<String>>,
    last_ok_ms: Arc<AtomicU64>,
}

impl ReportState {
    fn new() -> Self {
        ReportState {
            device_id: api::device_id(),
            running: Arc::new(AtomicBool::new(false)),
            heartbeat_secs: Arc::new(AtomicU64::new(25)),
            verify_code: Arc::new(Mutex::new(String::new())),
            last_error: Arc::new(Mutex::new(String::new())),
            last_ok_ms: Arc::new(AtomicU64::new(0)),
        }
    }

    fn verify_code(&self) -> String {
        self.verify_code.lock().map(|v| v.clone()).unwrap_or_default()
    }

    fn status_json(&self) -> serde_json::Value {
        serde_json::json!({
            "deviceId": self.device_id,
            "reporting": self.running.load(Ordering::Relaxed),
            "heartbeat": self.heartbeat_secs.load(Ordering::Relaxed),
            "verifyCode": self.verify_code(),
            "lastOkMs": self.last_ok_ms.load(Ordering::Relaxed),
            "lastError": self.last_error.lock().map(|e| e.clone()).unwrap_or_default(),
        })
    }
}

struct AppState {
    session: Arc<Mutex<Session>>,
    host: Arc<Mutex<host::Host>>,
    report: Arc<ReportState>,
}

#[tauri::command]
fn vanta_version() -> String {
    format!("{} · Tauri", env!("CARGO_PKG_VERSION"))
}

#[tauri::command(async)]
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

/// 局域网探活：按顺序逐个 TCP 连接 ip:port（每条 1.5 秒超时），返回第一个连得上的 IP。
///
/// 这是判断「能不能直连」的唯一可靠依据：同网段不代表能通（AP 隔离、访客网络），
/// 不同网段也不代表不通（ZeroTier）。只要 TCP 建得起来就是同一张可达网。
#[tauri::command(async)]
fn probe_lan(app: tauri::AppHandle, candidates: String, port: u16) -> Option<String> {
    let port = if port == 0 { 8899 } else { port };
    let mut tried = 0usize;
    for raw in candidates.split(',') {
        let ip = raw.trim();
        if ip.is_empty() {
            continue;
        }
        tried += 1;
        let addr: std::net::SocketAddr = match format!("{ip}:{port}").parse() {
            Ok(a) => a,
            Err(_) => {
                session::log(&app, &format!("局域网候选 {ip}:{port} 地址不合法，跳过"));
                continue;
            }
        };
        match std::net::TcpStream::connect_timeout(&addr, std::time::Duration::from_millis(800)) {
            Ok(_) => {
                session::log(&app, &format!("{ip}:{port} 可达，走直连"));
                return Some(ip.to_string());
            }
            Err(e) => {
                session::log(&app, &format!("局域网候选 {ip}:{port} 不可达（{e}）"));
            }
        }
    }
    if tried == 0 {
        session::log(&app, "被控端没有上报局域网地址，直接走中继");
    } else {
        session::log(&app, "全部局域网候选都不可达，切中继");
    }
    None
}

#[tauri::command(async)]
fn disconnect(state: State<'_, AppState>, reason: String) -> Result<(), String> {
    let mut s = state.session.lock().map_err(|e| e.to_string())?;
    s.disconnect(reason);
    Ok(())
}

#[tauri::command(async)]
fn send_touch(state: State<'_, AppState>, x: i32, y: i32, action: u8) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_touch(x, y, action)
}

#[tauri::command(async)]
fn send_key(state: State<'_, AppState>, code: i32) -> Result<(), String> {
    if !settings::load().allow_input {
        return Err("设置里关掉了「允许控制端发送按键与文字」".into());
    }
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_key(code)
}

#[tauri::command(async)]
fn send_text(state: State<'_, AppState>, text: String) -> Result<(), String> {
    if !settings::load().allow_input {
        return Err("设置里关掉了「允许控制端发送按键与文字」".into());
    }
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_text(&text)
}

#[tauri::command(async)]
fn set_quality(state: State<'_, AppState>, bitrate: i32, drop: i32) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_quality(bitrate, drop)
}

#[tauri::command(async)]
fn set_codec(state: State<'_, AppState>, codec: i32) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_codec(codec)
}

#[tauri::command(async)]
fn set_audio(state: State<'_, AppState>, on: bool) -> Result<(), String> {
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.set_audio(on)
}

/// 前端轮询：帧序号变了就拉一次二进制
#[tauri::command(async)]
fn frame_seq(state: State<'_, AppState>) -> u64 {
    state.session.lock().map(|s| s.frame_seq()).unwrap_or(0)
}

#[tauri::command(async)]
fn frame_dims(state: State<'_, AppState>) -> (i32, i32) {
    state.session.lock().map(|s| s.frame_dims()).unwrap_or((1600, 900))
}

#[tauri::command(async)]
fn frame_data(state: State<'_, AppState>) -> tauri::ipc::Response {
    let bytes = state.session.lock().map(|s| s.frame_bytes()).unwrap_or_default();
    tauri::ipc::Response::new(bytes)
}

#[tauri::command(async)]
fn frame_poll(state: State<'_, AppState>, since: u64) -> tauri::ipc::Response {
    let bytes = state.session.lock().map(|s| s.frame_poll(since)).unwrap_or_default();
    tauri::ipc::Response::new(bytes)
}

#[tauri::command(async)]
fn decode_info(state: State<'_, AppState>) -> serde_json::Value {
    match state.session.lock() {
        Ok(s) => serde_json::json!({
            "ffmpeg": s.ffmpeg_path(),
        }),
        Err(_) => serde_json::json!({ "ffmpeg": null }),
    }
}

#[tauri::command(async)]
fn clip_set(state: State<'_, AppState>, text: String) -> Result<(), String> {
    if !settings::load().allow_clipboard {
        return Err("设置里关掉了「允许控制端同步剪贴板」".into());
    }
    state.session.lock().map_err(|e| e.to_string())?.clip_set(&text)
}

#[tauri::command(async)]
fn clip_get(state: State<'_, AppState>) -> Result<(), String> {
    if !settings::load().allow_clipboard {
        return Err("设置里关掉了「允许控制端同步剪贴板」".into());
    }
    state.session.lock().map_err(|e| e.to_string())?.clip_get()
}

#[tauri::command(async)]
fn file_list(state: State<'_, AppState>, path: String) -> Result<(), String> {
    state.session.lock().map_err(|e| e.to_string())?.list_files(&path)
}

#[tauri::command(async)]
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
///
/// 登录状态下的顺序：先上报拿 verify_code → 用它当 PIN 开服务 → 起 25 秒心跳线程。
#[tauri::command(async)]
fn host_toggle(
    app: tauri::AppHandle,
    state: State<'_, AppState>,
    on: bool,
) -> Result<String, String> {
    if !on {
        stop_reporting(&state);
        let mut h = state.host.lock().map_err(|e| e.to_string())?;
        h.stop();
        let _ = app.emit(
            "vanta:host",
            serde_json::json!({ "state": "stopped", "pin": "", "seconds": 0 }),
        );
        return Ok(String::new());
    }

    // 先上报（失败不阻塞开服务，但要把错误抛给界面）
    let reported = match report_once(&state) {
        Ok(code) => Some(code),
        Err(e) => {
            let _ = app.emit(
                "vanta:log",
                serde_json::json!({ "msg": format!("上报设备失败（{}）：{e}", api::active_base()) }),
            );
            None
        }
    };

    let pin = {
        let mut h = state.host.lock().map_err(|e| e.to_string())?;
        let st = settings::load();
        h.set_port(st.host_port);
        let wanted = reported.clone().or_else(|| settings::pin_for_host(&st));
        h.start_with_pin(Some(app.clone()), wanted)?
    };

    start_reporting(app.clone(), &state);
    let _ = app.emit(
        "vanta:log",
        serde_json::json!({ "msg": format!("被控服务已启动，识别码 {pin}") }),
    );
    let _ = app.emit(
        "vanta:host",
        serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
    );
    Ok(pin)
}

/// 断开所有控制端（被控中页的按钮）
#[tauri::command(async)]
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

/// 查询被控状态（供 UI 刷新）：识别码 = 账号下发的 verify_code
#[tauri::command(async)]
fn host_status(state: State<'_, AppState>) -> serde_json::Value {
    let report = state.report.status_json();
    let mut v = match state.host.lock() {
        Ok(h) => serde_json::json!({
            "running": h.is_running(),
            "pin": h.pin(),
            "controlled": h.is_controlled(),
            "seconds": h.controlled_seconds(),
            "device": h.controlled_by(),
        }),
        Err(_) => serde_json::json!({ "running": false, "pin": "", "controlled": false, "seconds": 0, "device": "" }),
    };
    if let Some(o) = v.as_object_mut() {
        o.insert("verifyCode".into(), report["verifyCode"].clone());
        o.insert("deviceId".into(), report["deviceId"].clone());
        o.insert("reporting".into(), report["reporting"].clone());
        o.insert("heartbeat".into(), report["heartbeat"].clone());
        o.insert("lastError".into(), report["lastError"].clone());
    }
    v
}

#[tauri::command(async)]
fn is_connected(state: State<'_, AppState>) -> bool {
    state.session.lock().map(|s| s.is_connected()).unwrap_or(false)
}

/* ------------------------------ 账号 ------------------------------ */

fn session_json(s: &api::Session) -> serde_json::Value {
    serde_json::json!({
        "apiBase": api::active_base(),
        "loggedIn": s.logged_in(),
        "username": s.username,
        "uid": s.uid,
        "remainSecs": s.remain_secs(),
    })
}

/// 启动时检查登录态：前端拿这个决定显示登录页还是主界面
#[tauri::command]
fn api_status(state: State<'_, AppState>) -> serde_json::Value {
    let s = api::load_session();
    let mut v = session_json(&s);
    if let Some(o) = v.as_object_mut() {
        o.insert("report".into(), state.report.status_json());
        o.insert("deviceId".into(), serde_json::json!(state.report.device_id.clone()));
    }
    v
}

#[tauri::command(async)]
fn api_login(
    app: tauri::AppHandle,
    username: String,
    password: String,
) -> Result<serde_json::Value, String> {
    let s = api::login(username.trim(), &password)?;
    let _ = app.emit(
        "vanta:log",
        serde_json::json!({ "msg": format!("已登录：{}（uid {}）", s.username, s.uid) }),
    );
    Ok(session_json(&s))
}

#[tauri::command(async)]
fn api_register(
    app: tauri::AppHandle,
    username: String,
    password: String,
) -> Result<serde_json::Value, String> {
    let s = api::register(username.trim(), &password)?;
    let _ = app.emit(
        "vanta:log",
        serde_json::json!({ "msg": format!("注册并登录：{}（uid {}）", s.username, s.uid) }),
    );
    Ok(session_json(&s))
}

#[tauri::command(async)]
fn api_logout(app: tauri::AppHandle, state: State<'_, AppState>) -> serde_json::Value {
    stop_reporting(&state);
    api::clear_session();
    if let Ok(mut h) = state.host.lock() {
        h.stop();
    }
    if let Ok(mut v) = state.report.verify_code.lock() {
        v.clear();
    }
    let _ = app.emit(
        "vanta:host",
        serde_json::json!({ "state": "stopped", "pin": "", "seconds": 0 }),
    );
    let _ = app.emit("vanta:log", serde_json::json!({ "msg": "已退出登录" }));
    session_json(&api::Session::default())
}

#[tauri::command(async)]
fn api_devices(state: State<'_, AppState>) -> Result<serde_json::Value, String> {
    let s = api::load_session();
    if !s.logged_in() {
        return Err("请先登录".into());
    }
    let list = api::devices(&s)?;
    Ok(serde_json::json!({
        "devices": list,
        "deviceId": state.report.device_id.clone(),
    }))
}

/// 连接前校验；同账号免 code（code 传空）
#[tauri::command(async)]
fn api_lookup(device_id: String, code: String) -> Result<api::Device, String> {
    let s = api::load_session();
    if !s.logged_in() {
        return Err("请先登录".into());
    }
    api::lookup(&s, &device_id, &code)
}

#[tauri::command(async)]
fn api_rename(device_id: String, name: String) -> Result<(), String> {
    let s = api::load_session();
    if !s.logged_in() {
        return Err("请先登录".into());
    }
    api::rename(&s, &device_id, &name)
}

#[tauri::command(async)]
fn api_delete(device_id: String) -> Result<(), String> {
    let s = api::load_session();
    if !s.logged_in() {
        return Err("请先登录".into());
    }
    api::delete(&s, &device_id)
}

#[tauri::command]
fn host_name() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "我的电脑".to_string())
}

/* ------------------- 被控端上报：verify_code + 心跳 ------------------- */

fn stop_reporting(state: &AppState) {
    state.report.running.store(false, Ordering::Relaxed);
}

/// 上报一次：拿握手用的 6 位 verify_code，顺便把被控服务的 PIN 改成它
fn report_once(state: &AppState) -> Result<String, String> {
    let s = api::load_session();
    if !s.logged_in() {
        return Err("未登录".into());
    }
    let r = api::report_device(&s, &state.report.device_id, &host_name())?;
    if let Ok(mut v) = state.report.verify_code.lock() {
        *v = r.verify_code.clone();
    }
    state
        .report
        .heartbeat_secs
        .store(r.heartbeat.max(5).min(25), Ordering::Relaxed);
    state.report.last_ok_ms.store(api::now_ms(), Ordering::Relaxed);
    if let Ok(mut e) = state.report.last_error.lock() {
        e.clear();
    }
    if let Ok(h) = state.host.lock() {
        h.set_pin(r.verify_code.clone());
    }
    Ok(r.verify_code)
}

/// 起一个 25 秒（或服务端给的间隔）循环上报的线程
fn start_reporting(app: tauri::AppHandle, state: &AppState) {
    if state.report.running.swap(true, Ordering::Relaxed) {
        return;
    }
    let host = state.host.clone();
    let device_id = state.report.device_id.clone();
    let verify = state.report.verify_code.clone();
    let hb = state.report.heartbeat_secs.clone();
    let last_ok = state.report.last_ok_ms.clone();
    let last_err = state.report.last_error.clone();
    let running = state.report.running.clone();

    std::thread::spawn(move || {
        while running.load(Ordering::Relaxed) {
            let secs = hb.load(Ordering::Relaxed).max(5);
            let s = api::load_session();
            if s.logged_in() {
                match api::report_device(&s, &device_id, &host_name()) {
                    Ok(r) => {
                        if let Ok(mut v) = verify.lock() {
                            *v = r.verify_code.clone();
                        }
                        hb.store(r.heartbeat.max(5).min(25), Ordering::Relaxed);
                        last_ok.store(api::now_ms(), Ordering::Relaxed);
                        if let Ok(mut e) = last_err.lock() {
                            e.clear();
                        }
                        if let Ok(h) = host.lock() {
                            h.set_pin(r.verify_code.clone());
                        }
                        let _ = app.emit(
                            "vanta:report",
                            serde_json::json!({
                                "ok": true,
                                "verifyCode": r.verify_code,
                                "heartbeat": r.heartbeat,
                                "deviceId": device_id,
                            }),
                        );
                    }
                    Err(e) => {
                        if let Ok(mut err) = last_err.lock() {
                            *err = e.clone();
                        }
                        let _ = app.emit(
                            "vanta:report",
                            serde_json::json!({ "ok": false, "error": e }),
                        );
                    }
                }
            }
            // 分片睡，退出能及时响应
            for _ in 0..secs {
                if !running.load(Ordering::Relaxed) {
                    return;
                }
                std::thread::sleep(std::time::Duration::from_secs(1));
            }
        }
    });
}

/* ------------------------------ 设置 ------------------------------ */

#[tauri::command]
fn settings_get() -> serde_json::Value {
    let s = settings::load();
    let mut v = serde_json::to_value(&s).unwrap_or(serde_json::json!({}));
    if let Some(obj) = v.as_object_mut() {
        obj.insert("autoStartReal".into(), serde_json::json!(settings::auto_start_enabled()));
        obj.insert("exe".into(), serde_json::json!(std::env::current_exe().map(|p| p.display().to_string()).unwrap_or_default()));
        obj.insert("settingsPath".into(), serde_json::json!(settings::path().display().to_string()));
        obj.insert("version".into(), serde_json::json!(env!("CARGO_PKG_VERSION")));
    }
    v
}

#[tauri::command]
fn settings_save(
    app: tauri::AppHandle,
    state: State<'_, AppState>,
    settings: settings::Settings,
) -> Result<serde_json::Value, String> {
    // 端口改了：被控服务没跑就同步给 host
    if let Ok(h) = state.host.lock() {
        h.set_port(settings.host_port);
    }
    settings::save(&settings)?;
    let _ = app.emit(
        "vanta:log",
        serde_json::json!({ "msg": "设置已保存" }),
    );
    Ok(settings_get())
}

/// 隐私黑屏：让被控端物理屏幕熄灭（亮度 0），画面照常传输
#[tauri::command(async)]
fn privacy_set(state: State<'_, AppState>, on: bool) -> Result<bool, String> {
    state.session.lock().map_err(|e| e.to_string())?.set_privacy(on)?;
    Ok(on)
}

/// 会话实时数据：RTT / fps / kbps
#[tauri::command(async)]
fn net_stats(state: State<'_, AppState>) -> serde_json::Value {
    let connected = state.session.lock().map(|s| s.net_stats()).unwrap_or_else(|_| serde_json::json!({}));
    let mut v = connected;
    if let Some(o) = v.as_object_mut() {
        o.insert("privacy".into(), serde_json::json!(privacy_state(&state)));
    }
    v
}

fn privacy_state(state: &State<'_, AppState>) -> bool {
    state.session.lock().map(|s| s.privacy()).unwrap_or(false)
}

/// 文件传输进度（上传 / 下载各一条）
#[tauri::command(async)]
fn transfer_status(state: State<'_, AppState>) -> serde_json::Value {
    state.session.lock().map(|s| s.transfer_status()).unwrap_or_else(|_| serde_json::json!({}))
}

/// 真实 ping：用一次账号服务的 lookup 往返时间衡量该设备当前的可达延迟
#[tauri::command(async)]
fn device_ping(device_id: String, code: String) -> serde_json::Value {
    let sess = api::load_session();
    if sess.token.is_empty() {
        return serde_json::json!({ "ok": false, "ms": 0, "msg": "未登录" });
    }
    let t0 = std::time::Instant::now();
    let r = api::lookup(&sess, &device_id, &code);
    let ms = t0.elapsed().as_millis() as u64;
    serde_json::json!({ "ok": r.is_ok(), "ms": ms, "msg": r.err().unwrap_or_default() })
}

/// 把画布截图（data:image/png;base64,...）存到 图片\VANTA 下
#[tauri::command(async)]
fn save_screenshot(data_url: String) -> Result<String, String> {
    let b64 = data_url
        .split(",")
        .nth(1)
        .ok_or_else(|| "截图数据无效".to_string())?;
    let bytes = base64_decode(b64)?;
    let home = std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into());
    let dir = std::path::Path::new(&home).join("Pictures").join("VANTA");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let path = dir.join(format!("vanta-{ts}.png"));
    std::fs::write(&path, bytes).map_err(|e| e.to_string())?;
    Ok(path.display().to_string())
}

/// 不引入额外依赖的最小 base64 解码
fn base64_decode(s: &str) -> Result<Vec<u8>, String> {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut map = [255u8; 256];
    for (i, c) in TABLE.iter().enumerate() {
        map[*c as usize] = i as u8;
    }
    let mut out = Vec::with_capacity(s.len() * 3 / 4);
    let mut buf: u32 = 0;
    let mut bits = 0;
    for ch in s.bytes() {
        if ch == b'=' || ch == b'\n' || ch == b'\r' || ch == b' ' {
            continue;
        }
        let v = map[ch as usize];
        if v == 255 {
            return Err("base64 字符非法".into());
        }
        buf = (buf << 6) | v as u32;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push(((buf >> bits) & 0xFF) as u8);
        }
    }
    Ok(out)
}

/// 列本地目录（文件传输页的左侧面板）
#[tauri::command(async)]
fn local_list(dir: String) -> serde_json::Value {
    let path = if dir.trim().is_empty() {
        std::env::var("USERPROFILE").unwrap_or_else(|_| "C:\\\\".into())
    } else {
        dir
    };
    let mut rows = Vec::new();
    match std::fs::read_dir(&path) {
        Ok(rd) => {
            for e in rd.flatten() {
                let md = match e.metadata() {
                    Ok(m) => m,
                    Err(_) => continue,
                };
                let name = e.file_name().to_string_lossy().to_string();
                if name.starts_with('.') {
                    continue;
                }
                rows.push(serde_json::json!({
                    "name": name,
                    "size": md.len(),
                    "dir": md.is_dir(),
                    "path": e.path().to_string_lossy(),
                }));
            }
            rows.sort_by(|a, b| {
                let ad = a["dir"].as_bool().unwrap_or(false);
                let bd = b["dir"].as_bool().unwrap_or(false);
                bd.cmp(&ad).then_with(|| {
                    a["name"].as_str().unwrap_or("").to_lowercase()
                        .cmp(&b["name"].as_str().unwrap_or("").to_lowercase())
                })
            });
        }
        Err(e) => return serde_json::json!({ "path": path, "rows": rows, "error": e.to_string() }),
    }
    serde_json::json!({ "path": path, "rows": rows })
}

/// 关闭窗口时隐藏到系统托盘（被控/远程会话继续在后台运行）
#[tauri::command]
fn hide_to_tray(app: AppHandle) -> Result<(), String> {
    let w = app
        .get_webview_window("main")
        .ok_or_else(|| "主窗口不存在".to_string())?;
    w.hide().map_err(|e| e.to_string())
}

/// 用户确认退出：放行关闭并结束进程
#[tauri::command]
fn quit_app(app: AppHandle) {
    QUITTING.store(true, Ordering::SeqCst);
    app.exit(0);
}

/// 在系统默认浏览器里打开链接（检查更新/帮助用）
#[tauri::command]
fn open_url(url: String) -> Result<(), String> {
    if !(url.starts_with("https://") || url.starts_with("http://")) {
        return Err("只允许 http/https 链接".into());
    }
    #[cfg(windows)]
    {
        let mut cmd = std::process::Command::new("cmd");
        cmd.args(["/C", "start", "", &url]);
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
        cmd.spawn().map_err(|e| e.to_string())?;
        Ok(())
    }
    #[cfg(not(windows))]
    {
        Err("当前平台不支持".into())
    }
}

fn main() {
    let app = tauri::Builder::default()
        .manage(AppState {
            session: Arc::new(Mutex::new(Session::new())),
            host: Arc::new(Mutex::new(host::Host::new())),
            report: Arc::new(ReportState::new()),
        })
        .setup(|app| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.show();
            }
            // 系统托盘：关闭窗口默认隐藏到这里，可从托盘恢复或真正退出
            let show_item = MenuItem::with_id(app, "tray-show", "显示主界面", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "tray-quit", "退出 VANTA", true, None::<&str>)?;
            let sep = PredefinedMenuItem::separator(app)?;
            let menu = Menu::with_items(app, &[&show_item, &sep, &quit_item])?;
            let mut tray = TrayIconBuilder::with_id("vanta-tray")
                .tooltip("VANTA 远程")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "tray-show" => show_main_window(app),
                    "tray-quit" => {
                        QUITTING.store(true, Ordering::SeqCst);
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_main_window(tray.app_handle());
                    }
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;
            let handle = app.handle().clone();
            std::thread::spawn(move || {
                std::thread::sleep(std::time::Duration::from_millis(400));
                let _ = handle.emit("ui-ready", ());
            });

            // 设置生效：启动即开被控服务 / 阻止休眠
            {
                let st = settings::load();
                let app_h = app.handle().clone();
                let host_arc = app.state::<AppState>().host.clone();
                settings::spawn_sleep_keeper(host_arc.clone());
                if st.auto_host {
                    std::thread::spawn(move || {
                        std::thread::sleep(std::time::Duration::from_millis(1200));
                        let state = app_h.state::<AppState>();
                        let reported = report_once(&state).ok();
                        let pin = match host_arc.lock() {
                            Ok(mut h) => {
                                h.set_port(st.host_port);
                                match h.start_with_pin(
                                    Some(app_h.clone()),
                                    reported.clone().or_else(|| settings::pin_for_host(&st)),
                                ) {
                                    Ok(p) => p,
                                    Err(e) => {
                                        let _ = app_h.emit(
                                            "vanta:log",
                                            serde_json::json!({ "msg": format!("自动开启被控服务失败: {e}") }),
                                        );
                                        return;
                                    }
                                }
                            }
                            Err(_) => return,
                        };
                        start_reporting(app_h.clone(), &state);
                        let _ = app_h.emit(
                            "vanta:log",
                            serde_json::json!({ "msg": format!("按设置自动开启被控服务，识别码 {pin}") }),
                        );
                        let _ = app_h.emit(
                            "vanta:host",
                            serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
                        );
                    });
                }
            }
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
            probe_lan,
            send_touch,
            send_key,
            send_text,
            set_quality,
            set_codec,
            set_audio,
            frame_seq,
            frame_dims,
            frame_data,
            frame_poll,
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
            is_connected,
            api_status,
            api_register,
            api_login,
            api_logout,
            api_devices,
            api_lookup,
            api_rename,
            api_delete,
            settings_get,
            settings_save,
            privacy_set,
            net_stats,
            transfer_status,
            device_ping,
            local_list,
            save_screenshot,
            open_url,
            host_name,
            hide_to_tray,
            quit_app
        ])
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                if !QUITTING.load(Ordering::SeqCst) {
                    api.prevent_close();
                    let _ = window.emit("vanta:close-requested", ());
                }
            }
        })
        .build(tauri::generate_context!())
        .expect("VANTA 启动失败");

    app.run(|handle, event| {
        if let tauri::RunEvent::Exit = event {
            // 退出时把账号服务一起关掉，别留孤儿进程；顺手解掉「阻止休眠」
            if let Some(state) = handle.try_state::<AppState>() {
                stop_reporting(&state);
            }
            settings::release_sleep();
        }
    });
}
