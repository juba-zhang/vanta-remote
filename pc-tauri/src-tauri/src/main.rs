//! VANTA 桌面端 Tauri 版入口。
//!
//! 第一阶段：局域网直连 + JPEG 帧直传（被控端本来就支持 JPEG 模式），
//! 界面用 Web 技术还原网易 UU 远程的风格。

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod account;
mod acctserver;
mod ffmpeg;
mod host;
mod link;
mod proto;
mod relay;
mod session;
mod settings;

use session::Session;
use std::sync::{Arc, Mutex};
use tauri::{Emitter, Manager, State};

struct AppState {
    session: Arc<Mutex<Session>>,
    host: Arc<Mutex<host::Host>>,
    acct: Arc<acctserver::AcctServer>,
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
    if !settings::load().allow_input {
        return Err("设置里关掉了「允许控制端发送按键与文字」".into());
    }
    let s = state.session.lock().map_err(|e| e.to_string())?;
    s.send_key(code)
}

#[tauri::command]
fn send_text(state: State<'_, AppState>, text: String) -> Result<(), String> {
    if !settings::load().allow_input {
        return Err("设置里关掉了「允许控制端发送按键与文字」".into());
    }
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
    if !settings::load().allow_clipboard {
        return Err("设置里关掉了「允许控制端同步剪贴板」".into());
    }
    state.session.lock().map_err(|e| e.to_string())?.clip_set(&text)
}

#[tauri::command]
fn clip_get(state: State<'_, AppState>) -> Result<(), String> {
    if !settings::load().allow_clipboard {
        return Err("设置里关掉了「允许控制端同步剪贴板」".into());
    }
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
        let st = settings::load();
        h.set_port(st.host_port);
        let pin = h.start_with_pin(Some(app.clone()), settings::pin_for_host(&st))?;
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

/* ------------------------------ 账号 ------------------------------ */

fn acct_json(a: &account::Account) -> serde_json::Value {
    serde_json::json!({
        "loggedIn": a.logged_in(),
        "server": a.server,
        "account": a.account,
        "nickname": a.nickname,
        "deviceId": a.device_id,
        "hasDevice": !a.device_id.is_empty() && !a.device_secret.is_empty(),
    })
}

#[tauri::command]
fn acct_status() -> serde_json::Value {
    let mut a = account::load();
    if a.server.is_empty() {
        a.server = account::default_server();
    }
    acct_json(&a)
}

#[tauri::command]
fn host_name() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "我的电脑".to_string())
}

#[tauri::command]
fn acct_register(server: String, account: String, password: String, nickname: String) -> Result<serde_json::Value, String> {
    let server = if server.trim().is_empty() { account::default_server() } else { server.trim().to_string() };
    let a = account::register(&server, account.trim(), &password, nickname.trim())?;
    Ok(acct_json(&a))
}

#[tauri::command]
fn acct_login(server: String, account: String, password: String) -> Result<serde_json::Value, String> {
    let server = if server.trim().is_empty() { account::default_server() } else { server.trim().to_string() };
    let a = account::login(&server, account.trim(), &password)?;
    Ok(acct_json(&a))
}

#[tauri::command]
fn acct_logout() -> Result<serde_json::Value, String> {
    account::clear()?;
    Ok(acct_json(&account::Account::default()))
}

#[tauri::command]
fn acct_bind_device(name: String) -> Result<serde_json::Value, String> {
    let mut a = account::load();
    if !a.logged_in() {
        return Err("请先登录账号".into());
    }
    let name = if name.trim().is_empty() { "我的电脑".to_string() } else { name.trim().to_string() };
    account::bind_device(&mut a, &name)?;
    Ok(acct_json(&a))
}

#[tauri::command]
fn acct_devices() -> Result<serde_json::Value, String> {
    let mut a = account::load();
    if !a.logged_in() {
        return Ok(serde_json::json!({ "devices": [], "loggedIn": false }));
    }
    let v = account::list_devices(&a)?;
    let mut list = v.get("devices").cloned().unwrap_or(serde_json::json!([]));
    // 服务端返回的设备列表里，标出哪个是本机
    if let Some(arr) = list.as_array_mut() {
        for d in arr.iter_mut() {
            let id = d
                .get("deviceId")
                .or_else(|| d.get("id"))
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            if let Some(obj) = d.as_object_mut() {
                obj.insert("self".into(), serde_json::json!(id == a.device_id));
            }
        }
    }
    a.server = if a.server.is_empty() { account::default_server() } else { a.server };
    Ok(serde_json::json!({ "devices": list, "loggedIn": true, "account": a.account, "nickname": a.nickname }))
}

#[tauri::command]
fn acct_unbind(device_id: String) -> Result<serde_json::Value, String> {
    let mut a = account::load();
    if !a.logged_in() {
        return Err("请先登录账号".into());
    }
    account::unbind(&a, &device_id)?;
    if a.device_id == device_id {
        a.device_id.clear();
        a.device_secret.clear();
        let _ = account::save(&a);
    }
    Ok(acct_json(&a))
}

#[tauri::command]
fn acct_find(device_id: String) -> Result<serde_json::Value, String> {
    let mut a = account::load();
    if !a.logged_in() {
        return Err("请先登录账号".into());
    }
    if a.server.is_empty() {
        a.server = account::default_server();
    }
    account::find_device(&a, &device_id)
}

#[tauri::command]
fn acct_heartbeat_now(state: State<'_, AppState>) -> Result<(), String> {
    let mut a = account::load();
    if !a.logged_in() || a.device_id.is_empty() {
        return Ok(());
    }
    if a.server.is_empty() {
        a.server = account::default_server();
    }
    let relay_code = relay_code_now(&state.host);
    let (rh, rp) = relay_server_now();
    let (lip, lport) = lan_now(&state.host);
    account::heartbeat(&a, &relay_code, &rh, rp, &lip, lport)
}

/// 本机被控服务监听端口 + 局域网地址（没开被控服务就只报地址）
fn lan_now(host: &Arc<Mutex<host::Host>>) -> (String, u16) {
    let ip = account::local_lan_ip();
    let port = host.lock().map(|h| if h.is_running() { h.port() } else { 0 }).unwrap_or(0);
    (ip, port)
}

/* --------------------------- 内置账号服务 --------------------------- */

#[tauri::command]
fn acct_server_status(state: State<'_, AppState>) -> serde_json::Value {
    state.acct.status()
}

#[tauri::command]
fn acct_server_start(
    app: tauri::AppHandle,
    state: State<'_, AppState>,
    port: Option<u16>,
) -> Result<serde_json::Value, String> {
    let p = port.unwrap_or(acctserver::DEFAULT_PORT);
    let r = state.acct.start(&app, p)?;
    let _ = app.emit(
        "vanta:log",
        serde_json::json!({ "msg": format!("账号服务已启动：http://127.0.0.1:{p}") }),
    );
    Ok(r)
}

#[tauri::command]
fn acct_server_stop(app: tauri::AppHandle, state: State<'_, AppState>) -> Result<serde_json::Value, String> {
    let r = state.acct.stop()?;
    let _ = app.emit("vanta:log", serde_json::json!({ "msg": "账号服务已停止" }));
    Ok(r)
}

/// 上报给账号服务的中继设备码：优先环境变量，其次用本机被控识别码
fn relay_code_now(host: &Arc<Mutex<host::Host>>) -> String {
    if let Ok(v) = std::env::var("VANTA_RELAY_DEVICE") {
        if !v.trim().is_empty() {
            return v.trim().to_string();
        }
    }
    host.lock().map(|h| h.pin()).unwrap_or_default()
}

/// 中继服务器地址：设置里填的优先，其次环境变量，都没有就上报空
fn relay_server_now() -> (String, u16) {
    let st = settings::load();
    if !st.relay_host.trim().is_empty() {
        return (st.relay_host.trim().to_string(), st.relay_port);
    }
    let host = std::env::var("VANTA_RELAY_HOST").unwrap_or_default();
    let port = std::env::var("VANTA_RELAY_PORT")
        .ok()
        .and_then(|p| p.trim().parse::<u16>().ok())
        .unwrap_or(0);
    (host.trim().to_string(), port)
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
            acct: Arc::new(acctserver::AcctServer::new()),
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

            // 设置生效：启动即开被控服务 / 阻止休眠
            {
                let st = settings::load();
                let app_h = app.handle().clone();
                let host_arc = app.state::<AppState>().host.clone();
                settings::spawn_sleep_keeper(host_arc.clone());
                if st.auto_host {
                    std::thread::spawn(move || {
                        std::thread::sleep(std::time::Duration::from_millis(1200));
                        if let Ok(mut h) = host_arc.lock() {
                            h.set_port(st.host_port);
                            match h.start_with_pin(Some(app_h.clone()), settings::pin_for_host(&st)) {
                                Ok(pin) => {
                                    let _ = app_h.emit(
                                        "vanta:log",
                                        serde_json::json!({ "msg": format!("按设置自动开启被控服务，识别码 {pin}") }),
                                    );
                                    let _ = app_h.emit(
                                        "vanta:host",
                                        serde_json::json!({ "state": "idle", "pin": pin, "seconds": 0 }),
                                    );
                                }
                                Err(e) => {
                                    let _ = app_h.emit(
                                        "vanta:log",
                                        serde_json::json!({ "msg": format!("自动开启被控服务失败: {e}") }),
                                    );
                                }
                            }
                        }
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
            // 账号心跳：登录且已绑定设备时每 20 秒上报一次在线状态与中继码
            {
                let host = app.state::<AppState>().host.clone();
                std::thread::spawn(move || loop {
                    std::thread::sleep(std::time::Duration::from_secs(20));
                    let mut a = account::load();
                    if !a.logged_in() || a.device_id.is_empty() || a.device_secret.is_empty() {
                        continue;
                    }
                    if a.server.is_empty() {
                        a.server = account::default_server();
                    }
                    let code = relay_code_now(&host);
                    let (rh, rp) = relay_server_now();
                    let (lip, lport) = lan_now(&host);
                    let _ = account::heartbeat(&a, &code, &rh, rp, &lip, lport);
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
            is_connected,
            acct_status,
            acct_register,
            acct_login,
            acct_logout,
            acct_bind_device,
            acct_devices,
            acct_unbind,
            acct_find,
            acct_heartbeat_now,
            acct_server_status,
            acct_server_start,
            acct_server_stop,
            settings_get,
            settings_save,
            open_url,
            host_name
        ])
        .build(tauri::generate_context!())
        .expect("VANTA 启动失败");

    app.run(|handle, event| {
        if let tauri::RunEvent::Exit = event {
            // 退出时把账号服务一起关掉，别留孤儿进程；顺手解掉「阻止休眠」
            if let Some(state) = handle.try_state::<AppState>() {
                let _ = state.acct.stop();
            }
            settings::release_sleep();
        }
    });
}
