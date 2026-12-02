package com.vanta.remote.net;

/**
 * VANTA 线协议常量。
 *
 * 一帧 = [type:u8][len:i32][payload:len bytes]
 * 所有多字节整数为 big-endian；字符串为 [len:i32][utf8 bytes]。
 */
public final class Proto {

    /** 协议版本，双方必须一致。 */
    public static final int VERSION = 1;

    /* ---- 握手 ---- */
    /** controller -> host: [i32 ver][str name][str pin] */
    public static final int T_HELLO = 0x01;
    /** host -> controller: [i32 status][str deviceName][i32 apiLevel][i32 screenW][i32 screenH][i32 rotation][str message] */
    public static final int T_HELLO_RESP = 0x02;

    /* ---- 视频 ---- */
    /**
     * host -> controller: [i32 codec][i32 width][i32 height][i32 rotation][bytes csd0][bytes csd1]
     * codec: 0 = H.264(AVC)，1 = H.265(HEVC)；HEVC 时 csd0 含 VPS+SPS+PPS，csd1 为空。
     */
    public static final int T_VIDEO_CONFIG = 0x10;
    /** host -> controller: [i64 ptsUs][i32 flags][bytes annexb]  flags bit0=keyframe */
    public static final int T_VIDEO_DATA = 0x11;
    /** controller -> host: 请求关键帧（控制端重建解码器后调用，被控端会立刻出 IDR） */
    public static final int T_REQ_KEY = 0x12;
    /** controller -> host: [i32 bitrate][i32 divisor] 画质档位，divisor=1 表示原生分辨率 */
    public static final int T_QUALITY = 0x13;

    /* ---- 音频 ---- */
    /** host -> controller: [i32 sampleRate][i32 channels][bytes asc]  asc=AAC AudioSpecificConfig */
    public static final int T_AUDIO_CONFIG = 0x14;
    /** host -> controller: [i64 ptsUs][bytes frame]  裸 AAC 帧（无 ADTS 头） */
    public static final int T_AUDIO_DATA = 0x15;
    /** controller -> host: [i32 on] 1=开音频 0=关 */
    public static final int T_AUDIO_ON = 0x16;
    /** controller -> host: [i32 codec] 请求切换编码格式（0=H.264 1=H.265） */
    public static final int T_CODEC_REQ = 0x17;

    /* ---- 根代理控制（App <-> root app_process） ---- */
    /* ---- JPEG 帧模式（PC 端 / 无硬件解码方用） ---- */
    /** controller -> host: [i32 mode] 0=优先 H.264/265，1=优先 JPEG，2=只支持 JPEG */
    public static final int T_VIDEO_FMT = 0x1D;
    /** host -> controller: [i32 w][i32 h][i64 ptsUs][bytes jpeg] */
    public static final int T_JPEG_FRAME = 0x1E;

    /** App -> 代理: [i32 codec][i32 width][i32 height][i32 bitrate] 开始虚拟屏采集 */
    public static final int T_VIDEO_START = 0x18;
    /** App -> 代理: 停止采集 */
    public static final int T_VIDEO_STOP = 0x19;
    /** App -> 代理: [i32 sampleRate][i32 channels] 开始音频采集 */
    public static final int T_AUDIO_START = 0x1A;
    /** App -> 代理: 停止音频采集 */
    public static final int T_AUDIO_STOP = 0x1B;
    /** App -> 代理: [i32 width][i32 height][i32 quality][i32 fps] 开始 JPEG 抓屏（给 PC 类对端） */
    public static final int T_JPEG_START = 0x1C;
    /** App -> 代理: 停止 JPEG 抓屏 */
    public static final int T_JPEG_STOP = 0x1F;

    /* ---- 输入 ---- */
    /** controller -> host: [i32 n] + n*[i32 id][f32 x][f32 y]  (当前按住的手指快照) */
    public static final int T_TOUCH = 0x20;
    /** controller -> host: [i32 keyCode][i32 action] */
    public static final int T_KEY = 0x21;
    /** controller -> host: [str text] */
    public static final int T_TEXT = 0x22;

    /* ---- 剪贴板 ---- */
    /** controller -> host: [str text] 只把文字写进被控端剪贴板（不粘贴） */
    public static final int T_CLIP_SET = 0x30;
    /** controller -> host: 请求被控端剪贴板内容 */
    public static final int T_CLIP_GET = 0x31;
    /** host -> controller: [str text] */
    public static final int T_CLIP_DATA = 0x32;

    /* ---- 控制/状态 ---- */
    public static final int T_PING = 0x40;
    public static final int T_PONG = 0x41;
    /** 任一方: 结束会话 */
    public static final int T_BYE = 0x50;
    /** controller -> host: [u8 on] 隐私黑屏，1=把物理屏幕亮度调到 0（画面照常传输），0=恢复原亮度 */
    public static final int T_PRIVACY = 0x54;
    /** controller -> host: [str name][i64 size] 开始推送文件 */
    public static final int T_FILE_BEGIN = 0x33;
    /** controller -> host: [bytes chunk] 文件数据块 */
    public static final int T_FILE_CHUNK = 0x34;
    /** controller -> host: 文件发送结束 */
    public static final int T_FILE_END = 0x35;

    /* ---- 反向拉文件（控制端从被控端取） ---- */
    /** controller -> host: [str path] 空路径表示列出常用入口 */
    public static final int T_FILE_LIST_REQ = 0x36;
    /** host -> controller: [str path][i32 n] + n*[str name][i64 size][i32 flags]  flags bit0=目录 */
    public static final int T_FILE_LIST_RESP = 0x37;
    /** controller -> host: [str path] 请求下载某个文件 */
    public static final int T_FILE_PULL_REQ = 0x38;
    /** host -> controller: [str name][i64 size] */
    public static final int T_FILE_PULL_BEGIN = 0x39;
    /** host -> controller: 裸字节块（不带长度前缀，长度就是帧长） */
    public static final int T_FILE_PULL_CHUNK = 0x3A;
    /** host -> controller: 下载结束 */
    public static final int T_FILE_PULL_END = 0x3B;
    /** host -> controller: [str msg] 下载失败 */
    public static final int T_FILE_PULL_ERR = 0x3C;

    /** host -> controller: [i32 fps][i32 kbps] 供 UI 显示 */
    public static final int T_STATS = 0x51;
    /** host -> controller: [str msg] 日志/提示 */
    public static final int T_LOG = 0x52;

    /* ---- 编码格式 ---- */
    public static final int CODEC_AVC = 0;
    public static final int CODEC_HEVC = 1;

    public static String codecName(int codec) {
        return codec == CODEC_HEVC ? "H.265" : "H.264";
    }

    public static String mimeOf(int codec) {
        return codec == CODEC_HEVC ? "video/hevc" : "video/avc";
    }

    /* ---- 握手状态 ---- */
    public static final int ST_OK = 0;
    public static final int ST_BAD_PIN = 1;
    public static final int ST_BUSY = 2;
    public static final int ST_VERSION = 3;
    public static final int ST_NO_ROOT = 4;
    public static final int ST_ERROR = 5;
    public static final int ST_PIN_EXPIRED = 6;

    /** 单帧上限，防内存炸弹。视频关键帧可能上百 KB（全帧 AU）。 */
    public static final int MAX_FRAME = 8 * 1024 * 1024;

    private Proto() {
    }

    public static String typeName(int t) {
        switch (t) {
            case T_HELLO: return "HELLO";
            case T_HELLO_RESP: return "HELLO_RESP";
            case T_VIDEO_CONFIG: return "VIDEO_CONFIG";
            case T_VIDEO_DATA: return "VIDEO_DATA";
            case T_REQ_KEY: return "REQ_KEY";
            case T_QUALITY: return "QUALITY";
            case T_AUDIO_CONFIG: return "AUDIO_CONFIG";
            case T_AUDIO_DATA: return "AUDIO_DATA";
            case T_AUDIO_ON: return "AUDIO_ON";
            case T_CODEC_REQ: return "CODEC_REQ";
            case T_VIDEO_FMT: return "VIDEO_FMT";
            case T_JPEG_FRAME: return "JPEG_FRAME";
            case T_JPEG_START: return "JPEG_START";
            case T_JPEG_STOP: return "JPEG_STOP";
            case T_VIDEO_START: return "VIDEO_START";
            case T_VIDEO_STOP: return "VIDEO_STOP";
            case T_AUDIO_START: return "AUDIO_START";
            case T_AUDIO_STOP: return "AUDIO_STOP";
            case T_FILE_BEGIN: return "FILE_BEGIN";
            case T_FILE_CHUNK: return "FILE_CHUNK";
            case T_FILE_END: return "FILE_END";
            case T_FILE_LIST_REQ: return "FILE_LIST_REQ";
            case T_FILE_LIST_RESP: return "FILE_LIST_RESP";
            case T_FILE_PULL_REQ: return "FILE_PULL_REQ";
            case T_FILE_PULL_BEGIN: return "FILE_PULL_BEGIN";
            case T_FILE_PULL_CHUNK: return "FILE_PULL_CHUNK";
            case T_FILE_PULL_END: return "FILE_PULL_END";
            case T_FILE_PULL_ERR: return "FILE_PULL_ERR";
            case T_TOUCH: return "TOUCH";
            case T_KEY: return "KEY";
            case T_TEXT: return "TEXT";
            case T_CLIP_SET: return "CLIP_SET";
            case T_CLIP_GET: return "CLIP_GET";
            case T_CLIP_DATA: return "CLIP_DATA";
            case T_PING: return "PING";
            case T_PONG: return "PONG";
            case T_BYE: return "BYE";
            case T_PRIVACY: return "PRIVACY";
            case T_STATS: return "STATS";
            case T_LOG: return "LOG";
            default: return "0x" + Integer.toHexString(t);
        }
    }

    public static String statusName(int s) {
        switch (s) {
            case ST_OK: return "已连接";
            case ST_BAD_PIN: return "PIN 错误";
            case ST_BUSY: return "被控端忙";
            case ST_VERSION: return "协议版本不匹配";
            case ST_NO_ROOT: return "被控端未获得 root";
            case ST_ERROR: return "被控端异常";
            case ST_PIN_EXPIRED: return "PIN 已过期";
            default: return "未知状态 " + s;
        }
    }
}
