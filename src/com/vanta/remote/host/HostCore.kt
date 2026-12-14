package com.vanta.remote.host

import android.media.projection.MediaProjection

import android.content.Context
import com.vanta.remote.net.Proto
import com.vanta.remote.util.Util
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** 被控端运行态，供 Service 与 Activity 共享（单进程内）。 */
object HostCore {

    const val DEFAULT_PORT = 8899

    interface Listener {
        fun onHostStateChanged()
    }

    private val LISTENERS = CopyOnWriteArrayList<Listener>()
    private val LOGS = ArrayList<String>()
    private const val MAX_LOGS = 80
    private val TIME = SimpleDateFormat("HH:mm:ss", Locale.US)

    @JvmField
    @Volatile
    var running: Boolean = false

    @JvmField
    @Volatile
    var pin: String = ""

    @JvmField
    @Volatile
    var port: Int = DEFAULT_PORT

    @JvmField
    @Volatile
    var clientConnected: Boolean = false

    @JvmField
    @Volatile
    var clientInfo: String = ""

    @JvmField
    @Volatile
    var lastError: String = ""

    @JvmField
    @Volatile
    var statFps: Int = 0

    @JvmField
    @Volatile
    var statKbps: Int = 0

    /** 中继模式下的设备码 */
    @JvmField
    @Volatile
    var deviceCode: String = ""

    /** 一次性设备码：每次连接成功后自动换新码（中继模式） */
    @JvmField
    @Volatile
    var oneTimeCode: Boolean = true

    /** 初始码率（控制端可在会话中调整） */
    @JvmField
    @Volatile
    var bitrate: Int = 8000000

    /** 画面编码格式：Proto.CODEC_AVC(0) / CODEC_HEVC(1)，走根代理才支持 H.265 */
    @JvmField
    @Volatile
    var codec: Int = Proto.CODEC_AVC

    /** 是否允许把系统声音转给控制端（被控端开关，默认允许） */
    @JvmField
    @Volatile
    var audioEnabled: Boolean = true

    /** 投屏授权（免 root 转发系统声音用），由被控端界面申请 */
    var projection: MediaProjection? = null

    /** 当前输入注入方式：root 代理 / 无障碍（免 root） / shell input */
    @JvmField
    @Volatile
    var injectMode: String = "未就绪"

    /** 当前画面采集方式：根代理虚拟屏 / 投屏授权 / screenrecord */
    @JvmField
    @Volatile
    var captureMode: String = ""


    /** 一上来就用 JPEG 帧模式（给 PC 客户端用，可在会话中被对端切换） */
    @JvmField
    @Volatile
    var jpegOnly: Boolean = false

    /** JPEG 质量 20–95 */
    @JvmField
    @Volatile
    var jpegQuality: Int = 60

    /** JPEG 帧率上限 */
    @JvmField
    @Volatile
    var jpegFps: Int = 12

    /** PIN 有效期到期时间戳（0 表示不限制） */
    @JvmField
    @Volatile
    var pinExpiresAt: Long = 0

    /** 自定义 PIN 到期后进入「停止接受新连接」状态 */
    @JvmField
    @Volatile
    var pinExpired: Boolean = false

    /** 当前 PIN 有效期设置（分钟，0=永久） */
    @JvmField
    @Volatile
    var pinTtlMin: Int = 0

    @JvmStatic
    fun addListener(l: Listener?) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l)
    }

    @JvmStatic
    fun removeListener(l: Listener?) {
        LISTENERS.remove(l)
    }

    @JvmStatic
    fun log(msg: String) {
        android.util.Log.i("FYHost", msg)
        val line = TIME.format(Date()) + "  " + msg
        synchronized(LOGS) {
            LOGS.add(line)
            while (LOGS.size > MAX_LOGS) LOGS.removeAt(0)
        }
        notifyChanged()
    }

    @JvmStatic
    fun logText(): String {
        synchronized(LOGS) {
            val sb = StringBuilder()
            for (s in LOGS) sb.append(s).append('\n')
            return sb.toString()
        }
    }

    @JvmStatic
    fun clearLogs() {
        synchronized(LOGS) {
            LOGS.clear()
        }
    }

    /**
     * 生成并启用新的中继设备码（一次性设备码轮换 / 手动刷新）。
     * 返回新码，同时写回 SharedPreferences 供下次启动沿用。
     */
    @JvmStatic
    fun rotateDeviceCode(ctx: Context?): String {
        val code = Util.randomPin(6)
        deviceCode = code
        if (ctx != null) {
            ctx.getSharedPreferences("fy", Context.MODE_PRIVATE)
                .edit().putString("device_code", code).apply()
        }
        log("设备码已更新: " + code + (if (oneTimeCode) "（一次性设备码）" else ""))
        notifyChanged()
        return code
    }

    @JvmStatic
    fun notifyChanged() {
        for (l in LISTENERS) {
            try {
                l.onHostStateChanged()
            } catch (_: Throwable) {
            }
        }
    }
}
