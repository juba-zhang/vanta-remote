// 验证 host.rs 里的 NAL/访问单元拼装逻辑：直接喂一个事先抓好的 h264 文件。
// 用法：cargo run --example parse <file.h264>

use std::io::Read;

fn find_start_code(b: &[u8], from: usize) -> Option<usize> {
    let mut i = from;
    while i + 3 <= b.len() {
        if b[i] == 0
            && b[i + 1] == 0
            && (b[i + 2] == 1 || (i + 3 < b.len() && b[i + 2] == 0 && b[i + 3] == 1))
        {
            return Some(i);
        }
        i += 1;
    }
    None
}

fn code_len(b: &[u8]) -> usize {
    if b.len() >= 4 && b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 1 {
        4
    } else if b.len() >= 3 && b[0] == 0 && b[1] == 0 && b[2] == 1 {
        3
    } else {
        4
    }
}

fn main() {
    let path = std::env::args().nth(1).expect("需要 h264 文件路径");
    let mut f = std::fs::File::open(&path).expect("打开失败");
    let mut data = Vec::new();
    f.read_to_end(&mut data).unwrap();
    println!("[parse] 读入 {} 字节", data.len());

    let mut pending = data;
    let mut acc: Vec<u8> = Vec::new();
    let mut sps = 0usize;
    let mut pps = 0usize;
    let mut aus = 0usize;
    let mut keys = 0usize;
    loop {
        let start = match find_start_code(&pending, 0) {
            Some(s) => s,
            None => break,
        };
        let next = match find_start_code(&pending, start + 4) {
            Some(nx) => nx,
            None => break,
        };
        if next <= start + 3 {
            println!("[parse] 异常：next={next} start={start}");
            break;
        }
        let hdr = code_len(&pending[start..]);
        let nal_bytes = pending[start + hdr..next].to_vec();
        pending.drain(..next);
        if nal_bytes.is_empty() {
            continue;
        }
        let t = nal_bytes[0] & 0x1F;
        match t {
            7 => sps += 1,
            8 => pps += 1,
            _ => {}
        }
        let mut nal = vec![0u8, 0, 0, 1];
        nal.extend_from_slice(&nal_bytes);
        if t == 1 || t == 5 {
            acc.extend_from_slice(&nal);
            if aus < 6 || aus % 100 == 0 {
                println!(
                    "[parse] AU#{} len={} key={} (nal type={} len={})",
                    aus + 1,
                    acc.len(),
                    t == 5,
                    t,
                    nal_bytes.len()
                );
            }
            if t == 5 {
                keys += 1;
            }
            aus += 1;
            acc.clear();
        } else {
            acc.extend_from_slice(&nal);
        }
    }
    println!("[parse] 共 {aus} 个访问单元，关键帧 {keys}，SPS {sps} 个，PPS {pps} 个");
}
