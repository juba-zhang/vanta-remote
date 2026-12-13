package com.vanta.remote.net

/**
 * VANTA 线协议常量。
 *
 * 一帧 = [type:u8][len:i32][payload:len bytes]
 * 所有多字节整数为 big-endian；字符串为 [len:i32][utf8 bytes]。
 */
object Proto {

    /** 协议版本，双方必须一致。 */
    const val VERSION = 1

    /* ---- 握手 ---- */
    /** controller -> host: [i32 ver][str name][str pin] */
    const val T_HELLO = 0x01
    /** host -> controller: [i32 status][str deviceName][i32 apiLevel][i32 screenW][i32 screenH][i32 rotation][str message] */
    const val T_HELLO_RESP = 0x02

    /* ---- 视频 ---- */
    /**
     * host -> controller: [i32 codec][i32 width][i32 height][i32 rotation][bytes csd0][bytes csd1]
     * codec: 0 = H.264(AVC)，1 = H.265(HEVC)；HEVC 时 csd0 含 VPS+SPS+PPS，csd1 为空。
     */
    const val T_VIDEO_CONFIG = 0x10
    /** host -> controller: [i64 ptsUs][i32 flags][bytes annexb]  flags bit0=keyframe */
    const val T_VIDEO_DATA = 0x11
    /** controller -> host: 请求关键帧（控制端重建解码器后调用，被控端会立刻出 IDR） */
    const val T_REQ_KEY = 0x12
    /** controller -> host: [i32 bitrate][i32 divisor] 画质档位，divisor=1 表示原生分辨率 */
    const val T_QUALITY = 0x13

    /* ---- 音频 ---- */
    /** host -> controller: [i32 sampleRate][i32 channels][bytes asc]  asc=AAC AudioSpecificConfig */
    const val T_AUDIO_CONFIG = 0x14
    /** host -> controller: [i64 ptsUs][bytes frame]  裸 AAC 帧（无 ADTS 头） */
    const val T_AUDIO_DATA = 0x15
    /** controller -> host: [i32 on] 1=开音频 0=关 */
    const val T_AUDIO_ON = 0x16
    /** controller -> host: [i32 codec] 请求切换编码格式（0=H.264 1=H.265） */
    const val T_CODEC_REQ = 0x17

    /* ---- 根代理控制（App <-> root app_process） ---- */
    /* ---- JPEG 帧模式（PC 端 / 无硬件解码方用） ---- */
    /** controller -> host: [i32 mode] 0=优先 H.264/265，1=优先 JPEG，2=只支持 JPEG */
    const val T_VIDEO_FMT = 0x1D
    /** host -> controller: [i32 w][i32 h][i64 ptsUs][bytes jpeg] */
    const val T_JPEG_FRAME = 0x1E

    /** App -> 代理: [i32 codec][i32 width][i32 height][i32 bitrate] 开始虚拟屏采集 */
    const val T_VIDEO_START = 0x18
    /** App -> 代理: 停止采集 */
    const val T_VIDEO_STOP = 0x19
    /** App -> 代理: [i32 sampleRate][i32 channels] 开始音频采集 */
    const val T_AUDIO_START = 0x1A
    /** App -> 代理: 停止音频采集 */
    const val T_AUDIO_STOP = 0x1B
    /** App -> 代理: [i32 width][i32 height][i32 quality][i32 fps] 开始 JPEG 抓屏（给 PC 类对端） */
    const val T_JPEG_START = 0x1C
    /** App -> 代理: 停止 JPEG 抓屏 */
    const val T_JPEG_STOP = 0x1F

    /* ---- 输入 ---- */
    /** controller -> host: [i32 n] + n*[i32 id][f32 x][f32 y]  (当前按住的手指快照) */
    const val T_TOUCH = 0x20
    /** controller -> host: [i32 keyCode][i32 action] */
    const val T_KEY = 0x21
    /** controller -> host: [str text] */
    const val T_TEXT = 0x22

    /* ---- 剪贴板 ---- */
    /** controller -> host: [str text] 只把文字写进被控端剪贴板（不粘贴） */
    const val T_CLIP_SET = 0x30
    /** controller -> host: 请求被控端剪贴板内容 */
    const val T_CLIP_GET = 0x31
    /** host -> controller: [str text] */
    const val T_CLIP_DATA = 0x32

    /* ---- 语音对讲（控制端说话 -> 被控端播放） ---- */
    /** controller -> host: [u8 on] 打开/关闭被控端播放控制端麦克风 */
    const val T_MIC_ON = 0x60
    /** controller -> host: [i64 tsUs][bytes pcm16 16k mono] */
    const val T_MIC_DATA = 0x61

    /* ---- 控制/状态 ---- */
    const val T_PING = 0x40
    const val T_PONG = 0x41
    /** 任一方: 结束会话 */
    const val T_BYE = 0x50
    /** controller -> host: [u8 on] 隐私黑屏，1=把物理屏幕亮度调到 0（画面照常传输），0=恢复原亮度 */
    const val T_PRIVACY = 0x54
    /** controller -> host: [str name][i64 size] 开始推送文件 */
    const val T_FILE_BEGIN = 0x33
    /** controller -> host: [bytes chunk] 文件数据块 */
    const val T_FILE_CHUNK = 0x34
    /** controller -> host: 文件发送结束 */
    const val T_FILE_END = 0x35

    /* ---- 反向拉文件（控制端从被控端取） ---- */
    /** controller -> host: [str path] 空路径表示列出常用入口 */
    const val T_FILE_LIST_REQ = 0x36
    /** host -> controller: [str path][i32 n] + n*[str name][i64 size][i32 flags]  flags bit0=目录 */
    const val T_FILE_LIST_RESP = 0x37
    /** controller -> host: [str path] 请求下载某个文件 */
    const val T_FILE_PULL_REQ = 0x38
    /** host -> controller: [str name][i64 size] */
    const val T_FILE_PULL_BEGIN = 0x39
    /** host -> controller: 裸字节块（不带长度前缀，长度就是帧长） */
    const val T_FILE_PULL_CHUNK = 0x3A
    /** host -> controller: 下载结束 */
    const val T_FILE_PULL_END = 0x3B
    /** host -> controller: [str msg] 下载失败 */
    const val T_FILE_PULL_ERR = 0x3C
    /** 被控端 → 控制端：告诉发送方已收到的字节数，用于断点续传。 */
    const val T_FILE_RESUME = 0x3D

    /** host -> controller: [i32 fps][i32 kbps] 供 UI 显示 */
    const val T_STATS = 0x51
    /** host -> controller: [str msg] 日志/提示 */
    const val T_LOG = 0x52

    /* ---- 编码格式 ---- */
    const val CODEC_AVC = 0
    const val CODEC_HEVC = 1

    @JvmStatic
    fun codecName(codec: Int): String {
        return if (codec == CODEC_HEVC) "H.265" else "H.264"
    }

    @JvmStatic
    fun mimeOf(codec: Int): String {
        return if (codec == CODEC_HEVC) "video/hevc" else "video/avc"
    }

    /* ---- 握手状态 ---- */
    const val ST_OK = 0
    const val ST_BAD_PIN = 1
    const val ST_BUSY = 2
    const val ST_VERSION = 3
    const val ST_NO_ROOT = 4
    const val ST_ERROR = 5
    const val ST_PIN_EXPIRED = 6

    /** 单帧上限，防内存炸弹。视频关键帧可能上百 KB（全帧 AU）。 */
    const val MAX_FRAME = 8 * 1024 * 1024

    @JvmStatic
    fun typeName(t: Int): String {
        return when (t) {
            T_HELLO -> "HELLO"
            T_HELLO_RESP -> "HELLO_RESP"
            T_VIDEO_CONFIG -> "VIDEO_CONFIG"
            T_VIDEO_DATA -> "VIDEO_DATA"
            T_REQ_KEY -> "REQ_KEY"
            T_QUALITY -> "QUALITY"
            T_AUDIO_CONFIG -> "AUDIO_CONFIG"
            T_AUDIO_DATA -> "AUDIO_DATA"
            T_AUDIO_ON -> "AUDIO_ON"
            T_CODEC_REQ -> "CODEC_REQ"
            T_VIDEO_FMT -> "VIDEO_FMT"
            T_JPEG_FRAME -> "JPEG_FRAME"
            T_JPEG_START -> "JPEG_START"
            T_JPEG_STOP -> "JPEG_STOP"
            T_VIDEO_START -> "VIDEO_START"
            T_VIDEO_STOP -> "VIDEO_STOP"
            T_AUDIO_START -> "AUDIO_START"
            T_AUDIO_STOP -> "AUDIO_STOP"
            T_FILE_BEGIN -> "FILE_BEGIN"
            T_FILE_CHUNK -> "FILE_CHUNK"
            T_FILE_END -> "FILE_END"
            T_FILE_LIST_REQ -> "FILE_LIST_REQ"
            T_FILE_LIST_RESP -> "FILE_LIST_RESP"
            T_FILE_PULL_REQ -> "FILE_PULL_REQ"
            T_FILE_PULL_BEGIN -> "FILE_PULL_BEGIN"
            T_FILE_PULL_CHUNK -> "FILE_PULL_CHUNK"
            T_FILE_PULL_END -> "FILE_PULL_END"
            T_FILE_PULL_ERR -> "FILE_PULL_ERR"
            T_FILE_RESUME -> "FILE_RESUME"
            T_TOUCH -> "TOUCH"
            T_KEY -> "KEY"
            T_TEXT -> "TEXT"
            T_CLIP_SET -> "CLIP_SET"
            T_CLIP_GET -> "CLIP_GET"
            T_CLIP_DATA -> "CLIP_DATA"
        T_MIC_ON -> "MIC_ON"
        T_MIC_DATA -> "MIC_DATA"
            T_PING -> "PING"
            T_PONG -> "PONG"
            T_BYE -> "BYE"
            T_PRIVACY -> "PRIVACY"
            T_STATS -> "STATS"
            T_LOG -> "LOG"
            else -> "0x" + Integer.toHexString(t)
        }
    }

    @JvmStatic
    fun statusName(s: Int): String {
        return when (s) {
            ST_OK -> "已连接"
            ST_BAD_PIN -> "PIN 错误"
            ST_BUSY -> "被控端忙"
            ST_VERSION -> "协议版本不匹配"
            ST_NO_ROOT -> "被控端未获得 root"
            ST_ERROR -> "被控端异常"
            ST_PIN_EXPIRED -> "PIN 已过期"
            else -> "未知状态 " + s
        }
    }
}
