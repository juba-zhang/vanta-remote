//! 连接抽象：局域网直连是裸 TCP，公网中继是 TLS。
//!
//! TLS 流不能像 TcpStream 那样随手 clone，所以这里拆成两半：
//! `Out` 负责出站（直连时直接写 socket，TLS 时投递到队列），
//! `Inbound` 负责入站（直连时直接读 socket，TLS 时从队列里取解密后的字节）。

use crate::proto;
use std::io::{self, Read, Write};
use std::net::TcpStream;
use std::sync::mpsc::{Receiver, Sender};

/// 出站通道
pub enum Out {
    Tcp(TcpStream),
    Queue(Sender<Vec<u8>>),
}

impl Clone for Out {
    fn clone(&self) -> Self {
        match self {
            Out::Tcp(s) => match s.try_clone() {
                Ok(c) => Out::Tcp(c),
                Err(_) => {
                    let (tx, _rx) = std::sync::mpsc::channel();
                    Out::Queue(tx)
                }
            },
            Out::Queue(tx) => Out::Queue(tx.clone()),
        }
    }
}

impl Out {
    pub fn frame(&self, kind: u8, payload: &[u8]) -> io::Result<()> {
        let mut buf = Vec::with_capacity(5 + payload.len());
        buf.push(kind);
        buf.extend_from_slice(&(payload.len() as i32).to_be_bytes());
        buf.extend_from_slice(payload);
        match self {
            Out::Tcp(s) => {
                let mut w = s.try_clone()?;
                w.write_all(&buf)?;
                w.flush()
            }
            Out::Queue(tx) => tx
                .send(buf)
                .map_err(|_| io::Error::new(io::ErrorKind::BrokenPipe, "连接已关闭")),
        }
    }
}

/// 入站通道（实现 Read，可直接喂给 proto::read_frame）
pub struct Inbound {
    tcp: Option<TcpStream>,
    rx: Option<Receiver<Vec<u8>>>,
    pending: Vec<u8>,
    eof: bool,
}

impl Inbound {
    pub fn tcp(s: TcpStream) -> Self {
        Self {
            tcp: Some(s),
            rx: None,
            pending: Vec::new(),
            eof: false,
        }
    }

    pub fn queue(rx: Receiver<Vec<u8>>) -> Self {
        Self {
            tcp: None,
            rx: Some(rx),
            pending: Vec::new(),
            eof: false,
        }
    }

    pub fn set_timeout(&self, dur: Option<std::time::Duration>) {
        if let Some(t) = &self.tcp {
            let _ = t.set_read_timeout(dur);
        }
    }
}

impl Read for Inbound {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if let Some(t) = &mut self.tcp {
            return t.read(buf);
        }
        while self.pending.is_empty() {
            if self.eof {
                return Ok(0);
            }
            match self.rx.as_ref() {
                Some(rx) => match rx.recv() {
                    Ok(chunk) => self.pending = chunk,
                    Err(_) => {
                        self.eof = true;
                        return Ok(0);
                    }
                },
                None => return Ok(0),
            }
        }
        let n = buf.len().min(self.pending.len());
        buf[..n].copy_from_slice(&self.pending[..n]);
        self.pending.drain(..n);
        Ok(n)
    }
}

/// 从流里逐字节读一行（不能多读，后面还要交给帧协议）。
pub fn read_line<R: Read>(r: &mut R, max_len: usize) -> io::Result<Option<String>> {
    let mut buf = Vec::with_capacity(64);
    while buf.len() < max_len {
        let mut b = [0u8; 1];
        match r.read(&mut b) {
            Ok(0) => {
                return Ok(if buf.is_empty() {
                    None
                } else {
                    Some(String::from_utf8_lossy(&buf).to_string())
                })
            }
            Ok(_) => {
                if b[0] == b'\n' {
                    return Ok(Some(String::from_utf8_lossy(&buf).to_string()));
                }
                if b[0] != b'\r' {
                    buf.push(b[0]);
                }
            }
            Err(e) => return Err(e),
        }
    }
    Ok(Some(String::from_utf8_lossy(&buf).to_string()))
}

/// 把中继返回的 ERR 行翻译成人话（与 Java 端 explain() 对齐）。
pub fn explain(line: &str) -> String {
    let parts: Vec<&str> = line.splitn(3, ' ').collect();
    let code = parts.get(1).copied().unwrap_or("");
    let msg = parts.get(2).copied().unwrap_or(line);
    match code {
        "nohost" => "被控端还没在中继登记（先在手机上启动被控服务）".into(),
        "badpin" => "PIN 错误".into(),
        "busy" => "该设备已有控制端在线".into(),
        "timeout" => "被控端等待超时，请重新启动被控服务".into(),
        "replaced" => "同一设备码有新连接，本连接已断开".into(),
        "used" => "该设备码已被使用过（一次性设备码模式）".into(),
        "full" => "中继同时托管的被控端已达上限".into(),
        "nolist" => "该中继未开启设备列表查询".into(),
        _ => msg.to_string(),
    }
}

pub const _PROTO_MARK: u8 = proto::T_HELLO;
