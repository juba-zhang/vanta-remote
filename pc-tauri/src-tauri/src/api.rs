//! 账号服务客户端（对接服务端统一接口）
//!
//! 约定：
//!   - 服务器地址是常量 `API_BASE`，界面里不再让用户填
//!   - 响应统一 `{"code":0,"msg":"ok",...}`，`code != 0` 当作错误
//!   - 鉴权头 `Authorization: Bearer <token>`，token 有效期 7 天
//!   - 所有调用都是同步阻塞（reqwest blocking），在命令里直接调用
//!
//! 本地落盘：
//!   `%APPDATA%\VANTA\token.json`   登录态（token / uid / 用户名 / 过期时间）
//!   `%APPDATA%\VANTA\device-id.txt` 首次运行生成的机器唯一标识

use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

/// 账号服务地址：局域网优先，不可达再走 ZeroTier
pub const API_BASES: [&str; 2] = [
    "http://192.168.1.1:9100",
    "http://10.133.122.188:9100",
];

/// 最近一次成功的地址（界面显示用）
static ACTIVE_BASE: std::sync::OnceLock<std::sync::Mutex<String>> = std::sync::OnceLock::new();

fn active_slot() -> &'static std::sync::Mutex<String> {
    ACTIVE_BASE.get_or_init(|| std::sync::Mutex::new(API_BASES[0].to_string()))
}

pub fn active_base() -> String {
    active_slot()
        .lock()
        .map(|g| g.clone())
        .unwrap_or_else(|_| API_BASES[0].to_string())
}

fn remember_base(base: &str) {
    if let Ok(mut g) = active_slot().lock() {
        *g = base.to_string();
    }
}

fn base_order() -> Vec<String> {
    let first = active_base();
    let mut v = vec![first.clone()];
    for b in API_BASES {
        if *b != first {
            v.push(b.to_string());
        }
    }
    v
}

/// 请求超时
const TIMEOUT_SECS: u64 = 5;
/// token 有效期 7 天
pub const TOKEN_TTL_MS: u64 = 7 * 24 * 3600 * 1000;

pub fn data_dir() -> PathBuf {
    let base = std::env::var("APPDATA").unwrap_or_else(|_| ".".to_string());
    PathBuf::from(base).join("VANTA")
}

fn token_path() -> PathBuf {
    data_dir().join("token.json")
}

fn device_id_path() -> PathBuf {
    data_dir().join("device-id.txt")
}

/* ------------------------------ 登录态 ------------------------------ */

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Session {
    #[serde(default)]
    pub token: String,
    /// 服务端返回的是字符串（9 位十六进制），老版本是数字，这里统一成字符串
    #[serde(default)]
    pub uid: String,
    #[serde(default)]
    pub username: String,
    /// 换取 token 的时间（毫秒）；过期判断用 issuedAt + TOKEN_TTL_MS
    #[serde(default)]
    pub issued_at: u64,
}

impl Session {
    pub fn logged_in(&self) -> bool {
        !self.token.is_empty() && !self.username.is_empty() && !self.expired()
    }

    pub fn expired(&self) -> bool {
        if self.issued_at == 0 {
            return true;
        }
        now_ms().saturating_sub(self.issued_at) > TOKEN_TTL_MS
    }

    /// 剩余有效期（秒），给界面显示
    pub fn remain_secs(&self) -> u64 {
        let used = now_ms().saturating_sub(self.issued_at);
        (TOKEN_TTL_MS.saturating_sub(used)) / 1000
    }
}

pub fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

pub fn load_session() -> Session {
    let mut s: Session = std::fs::read_to_string(token_path())
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default();
    if s.expired() {
        // 过期了就当没登录，顺手清掉
        s = Session::default();
        let _ = std::fs::remove_file(token_path());
    }
    s
}

pub fn save_session(s: &Session) -> Result<(), String> {
    let p = token_path();
    if let Some(dir) = p.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(s).map_err(|e| e.to_string())?;
    std::fs::write(&p, text).map_err(|e| e.to_string())
}

pub fn clear_session() {
    let _ = std::fs::remove_file(token_path());
}

/* ------------------------------ 机器标识 ------------------------------ */

/// 机器唯一标识：首次生成 16 位十六进制并落盘，之后一直复用
pub fn device_id() -> String {
    let p = device_id_path();
    if let Ok(t) = std::fs::read_to_string(&p) {
        let t = t.trim().to_string();
        if !t.is_empty() {
            return t;
        }
    }
    let id = gen_device_id();
    if let Some(dir) = p.parent() {
        let _ = std::fs::create_dir_all(dir);
    }
    let _ = std::fs::write(&p, &id);
    id
}

fn gen_device_id() -> String {
    // 不引随机数库：把机器名、用户目录、当前时间混一起做两轮散列，取 16 位
    let mut seed = String::new();
    seed.push_str(&std::env::var("COMPUTERNAME").unwrap_or_default());
    seed.push_str(&std::env::var("USERPROFILE").unwrap_or_default());
    seed.push_str(&std::env::var("PROCESSOR_IDENTIFIER").unwrap_or_default());
    seed.push_str(&now_ms().to_string());
    seed.push_str(&std::process::id().to_string());

    let mut h1: u64 = 0xcbf2_9ce4_8422_2325;
    for b in seed.as_bytes() {
        h1 ^= *b as u64;
        h1 = h1.wrapping_mul(0x0000_0100_0000_01b3);
    }
    let mut h2: u64 = 0x9e37_79b9_7f4a_7c15;
    for b in seed.as_bytes().iter().rev() {
        h2 ^= *b as u64;
        h2 = h2.wrapping_mul(0xbf58_476d_1ce4_e5b9);
        h2 ^= h2 >> 29;
    }
    format!("{:016x}{:08x}", h1, (h2 >> 32) as u32)
}

/* ------------------------------ 响应 ------------------------------ */

#[derive(Debug, Deserialize)]
struct Envelope {
    #[serde(default)]
    code: i64,
    #[serde(default)]
    msg: String,
    #[serde(flatten)]
    rest: serde_json::Map<String, serde_json::Value>,
}

fn client() -> Result<reqwest::blocking::Client, String> {
    reqwest::blocking::Client::builder()
        .connect_timeout(Duration::from_secs(2))
        .timeout(Duration::from_secs(TIMEOUT_SECS))
        .user_agent("VANTA-Desktop/0.5")
        .build()
        .map_err(|e| format!("HTTP 客户端创建失败: {e}"))
}

fn check(resp: reqwest::blocking::Response) -> Result<serde_json::Map<String, serde_json::Value>, String> {
    let status = resp.status();
    let text = resp.text().map_err(|e| format!("读取响应失败: {e}"))?;
    let env: Envelope = serde_json::from_str(&text)
        .map_err(|_| format!("响应不是 JSON（HTTP {status}）: {}", clip(&text)))?;
    if env.code != 0 {
        return Err(if env.msg.is_empty() {
            format!("服务返回错误码 {}", env.code)
        } else {
            env.msg
        });
    }
    Ok(env.rest)
}

fn clip(s: &str) -> String {
    let s: String = s.chars().take(160).collect();
    s
}

/// 逐个地址尝试：只有"连不上/超时"才切下一个，业务错误（code != 0）直接返回
fn call_each<F>(path: &str, mut send: F) -> Result<serde_json::Map<String, serde_json::Value>, String>
where
    F: FnMut(&str) -> Result<serde_json::Map<String, serde_json::Value>, (String, bool)>,
{
    let mut last = String::new();
    for base in base_order() {
        match send(&base) {
            Ok(m) => {
                remember_base(&base);
                return Ok(m);
            }
            Err((msg, retryable)) => {
                if !retryable {
                    return Err(msg);
                }
                last = msg;
            }
        }
    }
    Err(if last.is_empty() {
        format!("账号服务不可达: {path}")
    } else {
        last
    })
}

fn post_json(
    path: &str,
    body: serde_json::Value,
    token: Option<&str>,
) -> Result<serde_json::Map<String, serde_json::Value>, String> {
    call_each(path, |base| {
        let mut req = client()
            .map_err(|e| (e, false))?
            .post(format!("{base}{path}"))
            .json(&body);
        if let Some(t) = token {
            req = req.bearer_auth(t);
        }
        match req.send() {
            Ok(r) => check(r).map_err(|e| (e, false)),
            Err(e) => Err((format!("请求 {path} 失败: {e}"), true)),
        }
    })
}

fn get_json(
    path_with_query: &str,
    token: Option<&str>,
) -> Result<serde_json::Map<String, serde_json::Value>, String> {
    call_each(path_with_query, |base| {
        let mut req = client().map_err(|e| (e, false))?.get(format!("{base}{path_with_query}"));
        if let Some(t) = token {
            req = req.bearer_auth(t);
        }
        match req.send() {
            Ok(r) => check(r).map_err(|e| (e, false)),
            Err(e) => Err((format!("请求 {path_with_query} 失败: {e}"), true)),
        }
    })
}

fn as_i64(v: &serde_json::Value) -> i64 {
    v.as_i64()
        .or_else(|| v.as_str().and_then(|s| s.parse().ok()))
        .unwrap_or(0)
}

fn as_str(v: &serde_json::Value) -> String {
    match v {
        serde_json::Value::String(s) => s.clone(),
        serde_json::Value::Number(n) => n.to_string(),
        serde_json::Value::Null => String::new(),
        _ => v.to_string(),
    }
}

/* ------------------------------ 账号接口 ------------------------------ */

fn take_session(m: &serde_json::Map<String, serde_json::Value>, username: &str) -> Result<Session, String> {
    let token = m.get("token").map(as_str).unwrap_or_default();
    if token.is_empty() {
        return Err("服务没有返回 token".into());
    }
    let uid = m
        .get("user")
        .and_then(|u| u.get("uid"))
        .or_else(|| m.get("uid"))
        .map(as_str)
        .unwrap_or_default();
    let s = Session {
        token,
        uid,
        username: username.to_string(),
        issued_at: now_ms(),
    };
    save_session(&s)?;
    Ok(s)
}

pub fn register(username: &str, password: &str) -> Result<Session, String> {
    let m = post_json(
        "/api/register",
        serde_json::json!({ "username": username, "password": password }),
        None,
    )?;
    take_session(&m, username)
}

pub fn login(username: &str, password: &str) -> Result<Session, String> {
    let m = post_json(
        "/api/login",
        serde_json::json!({ "username": username, "password": password }),
        None,
    )?;
    take_session(&m, username)
}

/* ------------------------------ 设备接口 ------------------------------ */

#[derive(Clone, Debug, Serialize)]
pub struct Reported {
    pub verify_code: String,
    /// 服务端建议的心跳间隔（秒），没给就按 25 秒
    pub heartbeat: u64,
}

/// 被控端上报：返回 6 位 verify_code 与心跳间隔
pub fn report_device(session: &Session, device_id: &str, name: &str) -> Result<Reported, String> {
    let m = post_json(
        "/api/device/report",
        serde_json::json!({ "device_id": device_id, "name": name, "os": os_name() }),
        Some(&session.token),
    )?;
    let verify_code = m.get("verify_code").map(as_str).unwrap_or_default();
    if verify_code.is_empty() {
        return Err("上报成功但没拿到 verify_code".into());
    }
    let hb = m.get("heartbeat").map(as_i64).unwrap_or(0);
    Ok(Reported {
        verify_code,
        heartbeat: if hb > 0 { hb as u64 } else { 25 },
    })
}

#[derive(Clone, Debug, Serialize)]
pub struct Device {
    pub device_id: String,
    pub name: String,
    pub os: String,
    pub verify_code: String,
    pub online: bool,
    /// 被控端上报的局域网候选地址（逗号分隔），控制端据此做 TCP 探活
    pub lan_ips: String,
    pub lan_port: u16,
}

impl Device {
    /// 从服务端返回的设备对象里取字段；缺字段一律回退到安全默认值
    pub fn from_json(d: &serde_json::Value) -> Device {
        Device {
            device_id: d.get("device_id").map(as_str).unwrap_or_default(),
            name: d.get("name").map(as_str).unwrap_or_default(),
            os: d.get("os").map(as_str).unwrap_or_default(),
            verify_code: d.get("verify_code").map(as_str).unwrap_or_default(),
            online: d
                .get("online")
                .map(|v| v.as_bool().unwrap_or(false))
                .unwrap_or(false),
            lan_ips: d.get("lan_ips").map(as_str).unwrap_or_default(),
            lan_port: d
                .get("lan_port")
                .map(as_i64)
                .filter(|v| *v > 0 && *v < 65536)
                .map(|v| v as u16)
                .unwrap_or(0),
        }
    }
}

pub fn devices(session: &Session) -> Result<Vec<Device>, String> {
    let m = get_json("/api/devices", Some(&session.token))?;
    let arr = m
        .get("devices")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    Ok(arr.iter().map(Device::from_json).collect())
}

/// 连接前校验：同账号免 code（传空字符串）。
/// 返回服务端最新的设备信息（含 lan_ips / lan_port），供连接流程直接选路。
pub fn lookup(session: &Session, device_id: &str, code: &str) -> Result<Device, String> {
    let q = format!(
        "/api/device/lookup?device_id={}&code={}",
        url_encode(device_id),
        url_encode(code)
    );
    let m = get_json(&q, Some(&session.token))?;
    // 服务端可能把设备嵌在 device 字段里，也可能平铺在根上
    if let Some(d) = m.get("device") {
        return Ok(Device::from_json(d));
    }
    Ok(Device::from_json(&serde_json::Value::Object(m)))
}

pub fn rename(session: &Session, device_id: &str, name: &str) -> Result<(), String> {
    post_json(
        "/api/device/rename",
        serde_json::json!({ "device_id": device_id, "name": name }),
        Some(&session.token),
    )
    .map(|_| ())
}

pub fn delete(session: &Session, device_id: &str) -> Result<(), String> {
    post_json(
        "/api/device/delete",
        serde_json::json!({ "device_id": device_id }),
        Some(&session.token),
    )
    .map(|_| ())
}

fn os_name() -> String {
    let arch = std::env::consts::ARCH;
    format!("windows-{arch}")
}

fn url_encode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}
