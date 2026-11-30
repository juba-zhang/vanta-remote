//! 账号客户端：登录/注册/设备绑定/心跳，令牌持久化到 `%APPDATA%\VANTA\account.json`。
//!
//! 只实现了最朴素的 HTTP/1.1 客户端（服务端是明文 HTTP，放到公网时建议前置反向代理做 HTTPS）。

use serde::{Deserialize, Serialize};
use std::io::{Read, Write};
use std::net::TcpStream;
use std::path::PathBuf;
use std::time::Duration;

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Account {
    #[serde(default)]
    pub server: String,
    #[serde(default)]
    pub token: String,
    #[serde(default)]
    pub account: String,
    #[serde(default)]
    pub nickname: String,
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub device_secret: String,
}

impl Account {
    pub fn logged_in(&self) -> bool {
        !self.token.is_empty() && !self.account.is_empty()
    }
}

pub fn default_server() -> String {
    std::env::var("VANTA_ACCOUNT_SERVER").unwrap_or_else(|_| "http://127.0.0.1:9100".to_string())
}

/// 本机局域网地址：连一个公网地址看内核选了哪个源地址（不真发包）。
pub fn local_lan_ip() -> String {
    match std::net::UdpSocket::bind("0.0.0.0:0") {
        Ok(s) => match s.connect("8.8.8.8:80") {
            Ok(_) => s
                .local_addr()
                .map(|a| a.ip().to_string())
                .unwrap_or_default(),
            Err(_) => String::new(),
        },
        Err(_) => String::new(),
    }
}

fn store_path() -> PathBuf {
    let base = std::env::var("APPDATA")
        .or_else(|_| std::env::var("HOME"))
        .unwrap_or_else(|_| ".".to_string());
    PathBuf::from(base).join("VANTA").join("account.json")
}

pub fn load() -> Account {
    let p = store_path();
    match std::fs::read_to_string(&p) {
        Ok(text) => serde_json::from_str(&text).unwrap_or_default(),
        Err(_) => Account::default(),
    }
}

pub fn save(a: &Account) -> Result<(), String> {
    let p = store_path();
    if let Some(dir) = p.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(a).map_err(|e| e.to_string())?;
    std::fs::write(&p, text).map_err(|e| e.to_string())
}

pub fn clear() -> Result<(), String> {
    let p = store_path();
    if p.exists() {
        std::fs::remove_file(&p).map_err(|e| e.to_string())?;
    }
    Ok(())
}

/* ------------------------------ HTTP ------------------------------ */

fn parse_server(server: &str) -> Result<(String, u16), String> {
    let s = server.trim();
    let s = s.strip_prefix("http://").unwrap_or(s);
    let (host, port) = match s.rsplit_once(':') {
        Some((h, p)) => (h.to_string(), p.parse::<u16>().unwrap_or(9100)),
        None => (s.to_string(), 80u16),
    };
    if host.is_empty() {
        return Err("账号服务地址无效".into());
    }
    Ok((host, port))
}

/// 发一个 JSON 请求，返回 (状态码, 响应体)。
pub fn request(
    server: &str,
    method: &str,
    path: &str,
    body: Option<&str>,
    token: Option<&str>,
) -> Result<(u16, String), String> {
    let (host, port) = parse_server(server)?;
    let addr = format!("{host}:{port}");
    let mut stream = TcpStream::connect_timeout(
        &addr
            .parse()
            .map_err(|_| format!("地址无效: {addr}"))?,
        Duration::from_secs(8),
    )
    .map_err(|e| format!("连不上账号服务 {addr}: {e}"))?;
    let _ = stream.set_read_timeout(Some(Duration::from_secs(15)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(15)));

    let payload = body.unwrap_or("");
    let mut req = String::new();
    req.push_str(&format!("{method} {path} HTTP/1.1\r\n"));
    req.push_str(&format!("Host: {addr}\r\n"));
    req.push_str("Connection: close\r\n");
    req.push_str("Accept: application/json\r\n");
    if !payload.is_empty() {
        req.push_str("Content-Type: application/json; charset=utf-8\r\n");
        req.push_str(&format!("Content-Length: {}\r\n", payload.as_bytes().len()));
    }
    if let Some(t) = token {
        if !t.is_empty() {
            req.push_str(&format!("Authorization: Bearer {t}\r\n"));
        }
    }
    req.push_str("\r\n");
    req.push_str(payload);

    stream
        .write_all(req.as_bytes())
        .map_err(|e| format!("发送请求失败: {e}"))?;
    let mut raw = Vec::new();
    let _ = stream.read_to_end(&mut raw);
    let text = String::from_utf8_lossy(&raw).to_string();
    let (head, body_text) = match text.split_once("\r\n\r\n") {
        Some((h, b)) => (h.to_string(), b.to_string()),
        None => (text.clone(), String::new()),
    };
    let status: u16 = head
        .lines()
        .next()
        .and_then(|l| l.split_whitespace().nth(1))
        .and_then(|s| s.parse().ok())
        .unwrap_or(0);
    // 处理 chunked（我们的服务端直接给 Content-Length，这里兜底一下）
    let body_out = if head.to_lowercase().contains("transfer-encoding: chunked") {
        dechunk(&body_text)
    } else {
        body_text
    };
    Ok((status, body_out))
}

fn dechunk(s: &str) -> String {
    let mut out = String::new();
    let mut rest = s;
    loop {
        let Some((size_line, tail)) = rest.split_once("\r\n") else {
            break;
        };
        let size = usize::from_str_radix(size_line.trim(), 16).unwrap_or(0);
        if size == 0 {
            break;
        }
        if tail.len() < size {
            out.push_str(tail);
            break;
        }
        out.push_str(&tail[..size]);
        rest = tail[size..].trim_start_matches("\r\n");
    }
    out
}

fn err_text(status: u16, body: &str) -> String {
    let msg = serde_json::from_str::<serde_json::Value>(body)
        .ok()
        .and_then(|v| v.get("error").and_then(|e| e.as_str()).map(|s| s.to_string()))
        .unwrap_or_else(|| body.trim().to_string());
    if msg.is_empty() {
        format!("服务返回 {status}")
    } else {
        msg
    }
}

/* ------------------------------ 业务 ------------------------------ */

pub fn register(
    server: &str,
    account: &str,
    password: &str,
    nickname: &str,
) -> Result<Account, String> {
    let body = serde_json::json!({
        "account": account, "password": password, "nickname": nickname
    })
    .to_string();
    let (st, resp) = request(server, "POST", "/api/register", Some(&body), None)?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    finish_login(server, &resp)
}

pub fn login(server: &str, account: &str, password: &str) -> Result<Account, String> {
    let body = serde_json::json!({ "account": account, "password": password }).to_string();
    let (st, resp) = request(server, "POST", "/api/login", Some(&body), None)?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    finish_login(server, &resp)
}

fn finish_login(server: &str, resp: &str) -> Result<Account, String> {
    let v: serde_json::Value =
        serde_json::from_str(resp).map_err(|e| format!("响应解析失败: {e}"))?;
    let token = v.get("token").and_then(|t| t.as_str()).unwrap_or("").to_string();
    if token.is_empty() {
        return Err("服务没有返回令牌".into());
    }
    let user = v.get("user").cloned().unwrap_or(serde_json::Value::Null);
    let mut a = load();
    a.server = server.to_string();
    a.token = token;
    a.account = user.get("account").and_then(|x| x.as_str()).unwrap_or("").to_string();
    a.nickname = user.get("nickname").and_then(|x| x.as_str()).unwrap_or("").to_string();
    save(&a)?;
    Ok(a)
}

pub fn me(a: &Account) -> Result<serde_json::Value, String> {
    let (st, resp) = request(&a.server, "GET", "/api/me", None, Some(&a.token))?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    serde_json::from_str(&resp).map_err(|e| e.to_string())
}

/// 绑定一台设备（本机作为被控端时用），成功后把设备 ID/密钥写回本地账号文件。
pub fn bind_device(a: &mut Account, name: &str) -> Result<(String, String), String> {
    let body = serde_json::json!({ "name": name }).to_string();
    let (st, resp) = request(&a.server, "POST", "/api/device/bind", Some(&body), Some(&a.token))?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    let v: serde_json::Value = serde_json::from_str(&resp).map_err(|e| e.to_string())?;
    let id = v.get("deviceId").and_then(|x| x.as_str()).unwrap_or("").to_string();
    let secret = v.get("deviceSecret").and_then(|x| x.as_str()).unwrap_or("").to_string();
    if id.is_empty() || secret.is_empty() {
        return Err("服务没有返回设备凭证".into());
    }
    a.device_id = id.clone();
    a.device_secret = secret.clone();
    save(a)?;
    Ok((id, secret))
}

pub fn list_devices(a: &Account) -> Result<serde_json::Value, String> {
    let (st, resp) = request(&a.server, "GET", "/api/device/list", None, Some(&a.token))?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    serde_json::from_str(&resp).map_err(|e| e.to_string())
}

pub fn unbind(a: &Account, device_id: &str) -> Result<(), String> {
    let body = serde_json::json!({ "deviceId": device_id }).to_string();
    let (st, resp) = request(&a.server, "POST", "/api/device/unbind", Some(&body), Some(&a.token))?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    Ok(())
}

/// 设备心跳：同时上报中继设备码/中继服务器与局域网地址，
/// 控制端在账号设备列表里点一下就能把参数填好，只剩识别码要问。
pub fn heartbeat(
    a: &Account,
    relay_code: &str,
    relay_host: &str,
    relay_port: u16,
    lan_ip: &str,
    lan_port: u16,
) -> Result<(), String> {
    if a.device_id.is_empty() || a.device_secret.is_empty() {
        return Err("本机还没绑定为账号设备".into());
    }
    let body = serde_json::json!({
        "deviceId": a.device_id,
        "deviceSecret": a.device_secret,
        "relayCode": relay_code,
        "relayHost": relay_host,
        "relayPort": relay_port,
        "lanIp": lan_ip,
        "lanPort": lan_port,
    })
    .to_string();
    let (st, resp) = request(&a.server, "POST", "/api/device/hb", Some(&body), None)?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    Ok(())
}

/// 按设备 ID 查在线状态与中继设备码
pub fn find_device(a: &Account, device_id: &str) -> Result<serde_json::Value, String> {
    let path = format!("/api/device/find?deviceId={device_id}");
    let (st, resp) = request(&a.server, "GET", &path, None, Some(&a.token))?;
    if st != 200 {
        return Err(err_text(st, &resp));
    }
    serde_json::from_str(&resp).map_err(|e| e.to_string())
}
