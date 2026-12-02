//! 协议常量与帧读写，和安卓端 `com.vanta.remote.net.Proto/Link` 完全一致：
//! `[type:u8][len:i32 BE][payload]`。

use std::io::{self, Read, Write};

pub const VERSION: i32 = 1;

pub const T_HELLO: u8 = 0x01;
pub const T_HELLO_RESP: u8 = 0x02;
pub const T_VIDEO_CONFIG: u8 = 0x10;
pub const T_VIDEO_DATA: u8 = 0x11;
pub const T_REQ_KEY: u8 = 0x12;
pub const T_QUALITY: u8 = 0x13;
pub const T_AUDIO_CONFIG: u8 = 0x14;
pub const T_AUDIO_DATA: u8 = 0x15;
pub const T_AUDIO_ON: u8 = 0x16;
pub const T_CODEC_REQ: u8 = 0x17;
pub const T_VIDEO_START: u8 = 0x18;
pub const T_VIDEO_STOP: u8 = 0x19;
pub const T_AUDIO_START: u8 = 0x1A;
pub const T_AUDIO_STOP: u8 = 0x1B;
pub const T_JPEG_START: u8 = 0x1C;
pub const T_VIDEO_FMT: u8 = 0x1D;
pub const T_JPEG_FRAME: u8 = 0x1E;
pub const T_JPEG_STOP: u8 = 0x1F;
pub const T_TOUCH: u8 = 0x20;
pub const T_KEY: u8 = 0x21;
pub const T_TEXT: u8 = 0x22;
pub const T_CLIP_SET: u8 = 0x30;
pub const T_CLIP_GET: u8 = 0x31;
pub const T_CLIP_DATA: u8 = 0x32;
pub const T_FILE_BEGIN: u8 = 0x33;
pub const T_FILE_CHUNK: u8 = 0x34;
pub const T_FILE_END: u8 = 0x35;
pub const T_FILE_LIST_REQ: u8 = 0x36;
pub const T_FILE_LIST_RESP: u8 = 0x37;
pub const T_FILE_PULL_REQ: u8 = 0x38;
pub const T_FILE_PULL_BEGIN: u8 = 0x39;
pub const T_FILE_PULL_CHUNK: u8 = 0x3A;
pub const T_FILE_PULL_END: u8 = 0x3B;
pub const T_FILE_PULL_ERR: u8 = 0x3C;
pub const T_PING: u8 = 0x40;
pub const T_PONG: u8 = 0x41;
pub const T_BYE: u8 = 0x50;
pub const T_STATS: u8 = 0x51;
pub const T_LOG: u8 = 0x52;
pub const T_PRIVACY: u8 = 0x54;

pub const ST_OK: i32 = 0;
pub const ST_BAD_PIN: i32 = 1;
pub const ST_BUSY: i32 = 2;
pub const ST_VERSION: i32 = 3;
pub const CODEC_AVC: i32 = 0;
pub const CODEC_HEVC: i32 = 1;

pub const MAX_FRAME: usize = 8 * 1024 * 1024;

pub struct Frame {
    pub kind: u8,
    pub data: Vec<u8>,
}

/// 读一帧。EOF 或协议错误返回 Err。
pub fn read_frame<R: Read>(r: &mut R) -> io::Result<Frame> {
    let mut head = [0u8; 5];
    r.read_exact(&mut head)?;
    let kind = head[0];
    let len = i32::from_be_bytes([head[1], head[2], head[3], head[4]]);
    if len < 0 || len as usize > MAX_FRAME {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            format!("帧长度非法: {len}"),
        ));
    }
    let mut data = vec![0u8; len as usize];
    if len > 0 {
        r.read_exact(&mut data)?;
    }
    Ok(Frame { kind, data })
}

pub fn write_frame<W: Write>(w: &mut W, kind: u8, payload: &[u8]) -> io::Result<()> {
    let mut buf = Vec::with_capacity(5 + payload.len());
    buf.push(kind);
    buf.extend_from_slice(&(payload.len() as i32).to_be_bytes());
    buf.extend_from_slice(payload);
    w.write_all(&buf)?;
    w.flush()
}

/* ---------------------------- 读参数 ---------------------------- */

pub struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    pub fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }

    pub fn i32(&mut self) -> i32 {
        if self.pos + 4 > self.data.len() {
            return 0;
        }
        let v = i32::from_be_bytes([
            self.data[self.pos],
            self.data[self.pos + 1],
            self.data[self.pos + 2],
            self.data[self.pos + 3],
        ]);
        self.pos += 4;
        v
    }

    pub fn f32(&mut self) -> f32 {
        if self.pos + 4 > self.data.len() {
            return 0.0;
        }
        let v = f32::from_be_bytes([
            self.data[self.pos],
            self.data[self.pos + 1],
            self.data[self.pos + 2],
            self.data[self.pos + 3],
        ]);
        self.pos += 4;
        v
    }

    pub fn u8(&mut self) -> u8 {
        if self.pos >= self.data.len() {
            return 0;
        }
        let v = self.data[self.pos];
        self.pos += 1;
        v
    }

    pub fn i64(&mut self) -> i64 {
        let hi = self.i32() as i64;
        let lo = self.i32() as u32 as i64;
        (hi << 32) | lo
    }

    pub fn utf(&mut self) -> String {
        let n = self.i32();
        if n <= 0 || self.pos + n as usize > self.data.len() {
            return String::new();
        }
        let s = String::from_utf8_lossy(&self.data[self.pos..self.pos + n as usize]).to_string();
        self.pos += n as usize;
        s
    }

    pub fn bytes(&mut self) -> Vec<u8> {
        let n = self.i32();
        if n <= 0 || self.pos + n as usize > self.data.len() {
            return Vec::new();
        }
        let v = self.data[self.pos..self.pos + n as usize].to_vec();
        self.pos += n as usize;
        v
    }
}

/* ---------------------------- 写参数 ---------------------------- */

#[derive(Default)]
pub struct Writer {
    buf: Vec<u8>,
}

impl Writer {
    pub fn new() -> Self {
        Self { buf: Vec::new() }
    }

    pub fn i32(mut self, v: i32) -> Self {
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    pub fn u8(mut self, v: u8) -> Self {
        self.buf.push(v);
        self
    }

    pub fn i64(mut self, v: i64) -> Self {
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    #[allow(dead_code)]
    pub fn f32(mut self, v: f32) -> Self {
        self.buf.extend_from_slice(&v.to_be_bytes());
        self
    }

    pub fn utf(mut self, s: &str) -> Self {
        let b = s.as_bytes();
        self.buf.extend_from_slice(&(b.len() as i32).to_be_bytes());
        self.buf.extend_from_slice(b);
        self
    }

    pub fn bytes(mut self, b: &[u8]) -> Self {
        self.buf.extend_from_slice(&(b.len() as i32).to_be_bytes());
        self.buf.extend_from_slice(b);
        self
    }

    pub fn done(self) -> Vec<u8> {
        self.buf
    }
}

pub fn status_name(st: i32) -> &'static str {
    match st {
        0 => "OK",
        1 => "PIN 错误",
        2 => "已被占用",
        3 => "版本不匹配",
        _ => "握手失败",
    }
}
