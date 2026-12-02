package com.vanta.remote.root

import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.IBinder
import android.view.Surface
import android.view.SurfaceControl
import com.vanta.remote.net.Proto
import java.io.IOException
import java.lang.reflect.Method
import java.nio.ByteBuffer

/**
 * 根代理侧的屏幕采集：SurfaceControl 虚拟屏 + MediaCodec 硬件编码。
 *
 * 为什么要自己搭这套，而不是继续用 screenrecord：
 *  - screenrecord 只会 H.264，且分辨率只能用「整除」方式缩放；
 *  - 它单个进程最长 180 秒，到点必重启，重启瞬间画面会卡一下；
 *  - 我们以 root 身份跑在 app_process 里，能直接拿到 SurfaceControl 的隐藏 API，
 *    就能像 scrcpy 那样把一个「虚拟显示器」重新映射到编码器的输入 Surface 上。
 *
 * 虚拟屏尺寸 = 编码尺寸，投影把整块物理屏缩放进这个尺寸，
 * 所以「分频」只是换一个更小的编码尺寸，物理屏分辨率保持不变。
 *
 * 所有隐藏 API 都走反射，并对不同 Android 版本做多次尝试（Transaction 版本 / 静态方法版本）。
 */
class ScreenEncoder(private val sink: Sink) {

    interface Sink {
        fun onConfig(codec: Int, csd0: ByteArray?, csd1: ByteArray?, width: Int, height: Int)

        fun onFrame(annexb: ByteArray, ptsUs: Long, keyframe: Boolean)

        fun onLog(msg: String)
    }

    @Volatile
    private var running = false
    private var loopThread: Thread? = null
    private var watchThread: Thread? = null

    /* 只在采集线程 / 参数接口之间共享，用锁保护 MediaCodec 的变更 */
    private val codecLock = Any()
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var displayToken: IBinder? = null

    /** DisplayManager 建出来的虚拟屏（Android 14+ 主路径） */
    private var virtualDisplay: Any? = null

    @Volatile
    private var curCodecType = Proto.CODEC_AVC
    @Volatile
    private var curBitrate = 8000000
    @Volatile
    private var curDivisor = 1
    @Volatile
    private var screenW = 0
    @Volatile
    private var screenH = 0

    @Volatile
    private var keyframePending = false
    @Volatile
    private var restartPending = false

    fun isRunning(): Boolean {
        return running
    }

    fun codecType(): Int {
        return curCodecType
    }

    fun bitrate(): Int {
        return curBitrate
    }

    fun divisor(): Int {
        return curDivisor
    }

    fun setDisplaySize(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            screenW = w
            screenH = h
        }
    }

    /** 启动采集。codec: Proto.CODEC_AVC / CODEC_HEVC。 */
    fun start(codecType: Int, bitrate: Int, divisor: Int) {
        if (running) {
            setParams(bitrate, divisor)
            return
        }
        curCodecType = codecType
        curBitrate = if (bitrate <= 0) 8000000 else bitrate
        curDivisor = if (divisor <= 0) 1 else divisor
        running = true
        val lt = Thread(Runnable { loop() }, "vanta-enc")
        lt.isDaemon = true
        loopThread = lt
        lt.start()
        val wt = Thread(Runnable { watch() }, "vanta-enc-watch")
        wt.isDaemon = true
        watchThread = wt
        wt.start()
    }

    fun stop() {
        running = false
        val t = watchThread
        if (t != null) t.interrupt()
        watchThread = null
        val l = loopThread
        if (l != null) l.interrupt()
        loopThread = null
        releaseAll()
    }

    /**
     * 运行中调整参数。码率立即生效；分辨率除数变化需要重建编码器 + 虚拟屏，
     * 由采集循环检测后自行重启。
     */
    fun setParams(newBitrate: Int, newDivisor: Int) {
        val divisorChanged = newDivisor > 0 && newDivisor != curDivisor
        if (newBitrate > 0) curBitrate = newBitrate
        if (newDivisor > 0) curDivisor = newDivisor
        if (divisorChanged) {
            restartPending = true
        } else {
            applyBitrate()
        }
    }

    fun requestKeyFrame() {
        keyframePending = true
    }

    private fun applyBitrate() {
        val c = codec
        if (c == null) return
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, curBitrate)
            c.setParameters(b)
        } catch (t: Throwable) {
            sink.onLog("调整码率失败: " + t)
        }
    }

    private fun encodeSize(): IntArray {
        val d = if (curDivisor <= 0) 1 else curDivisor
        var sw = screenW
        var sh = screenH
        if (sw <= 0 || sh <= 0) {
            sw = 1080
            sh = 1920
        }
        var w = sw / d
        var h = sh / d
        // 编码器普遍要求偶数尺寸
        if ((w and 1) != 0) w--
        if ((h and 1) != 0) h--
        if (w < 160) w = 160
        if (h < 160) h = 160
        return intArrayOf(w, h)
    }

    private fun loop() {
        var failures = 0
        while (running) {
            try {
                encodeOnce()
                failures = 0
            } catch (t: Throwable) {
                if (running) {
                    failures++
                    sink.onLog("采集失败(" + failures + "): " + t)
                }
            }
            if (!running) break
            val sleep = if (failures == 0) 200L else Math.min(8000L, 500L * (1L shl Math.min(failures, 4)))
            try {
                Thread.sleep(sleep)
            } catch (e: InterruptedException) {
                break
            }
        }
        sink.onLog("采集已停止")
    }

    @Throws(IOException::class)
    private fun encodeOnce() {
        val size = encodeSize()
        val w = size[0]
        val h = size[1]
        var mime = Proto.mimeOf(curCodecType)

        val c: MediaCodec = try {
            MediaCodec.createEncoderByType(mime)
        } catch (t: Throwable) {
            if (curCodecType == Proto.CODEC_HEVC) {
                sink.onLog("本机没有 H.265 硬件编码器，回退 H.264")
                curCodecType = Proto.CODEC_AVC
                mime = "video/avc"
                MediaCodec.createEncoderByType(mime)
            } else {
                throw t
            }
        }

        val fmt = MediaFormat.createVideoFormat(mime, w, h)
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, curBitrate)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        try {
            fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        } catch (ignored: Throwable) {
        }

        val surface: Surface = synchronized(codecLock) {
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val s = c.createInputSurface()
            inputSurface = s
            c.start()
            codec = c
            s
        }
        sink.onLog("采集启动 " + Proto.codecName(curCodecType) + " " + w + "x" + h
                + " @" + (curBitrate / 1000) + " kbps")

        val displayOk = createDisplay(surface, w, h)
        if (!displayOk) {
            sink.onLog("虚拟屏创建失败（系统可能禁用了 SurfaceControl 隐藏接口），采集不可用")
        }

        val info = MediaCodec.BufferInfo()
        val startAt = System.nanoTime() / 1000L
        try {
            while (running) {
                if (restartPending) {
                    restartPending = false
                    break
                }
                if (keyframePending) {
                    keyframePending = false
                    try {
                        val b = Bundle()
                        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                        c.setParameters(b)
                    } catch (ignored: Throwable) {
                    }
                }
                var idx = 0
                try {
                    idx = c.dequeueOutputBuffer(info, 10000L)
                } catch (t: Throwable) {
                    break
                }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    emitConfig(c.outputFormat)
                } else if (idx >= 0) {
                    val buf = c.getOutputBuffer(idx)
                    if (buf != null && info.size > 0) {
                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (!isConfig) {
                            val au = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.get(au, 0, info.size)
                            val key = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val pts = if (info.presentationTimeUs > 0)
                                info.presentationTimeUs
                            else
                                (System.nanoTime() / 1000L - startAt)
                            sink.onFrame(au, pts, key)
                        }
                    }
                    try {
                        c.releaseOutputBuffer(idx, false)
                    } catch (ignored: Throwable) {
                    }
                }
            }
        } finally {
            releaseAll()
        }
    }

    private fun emitConfig(f: MediaFormat) {
        try {
            val w = f.getInteger(MediaFormat.KEY_WIDTH)
            val h = f.getInteger(MediaFormat.KEY_HEIGHT)
            var csd0: ByteArray? = null
            var csd1: ByteArray? = null
            if (f.containsKey("csd-0")) {
                val b = f.getByteBuffer("csd-0")
                if (b != null) {
                    csd0 = ByteArray(b.remaining())
                    b.get(csd0)
                }
            }
            if (f.containsKey("csd-1")) {
                val b = f.getByteBuffer("csd-1")
                if (b != null) {
                    csd1 = ByteArray(b.remaining())
                    b.get(csd1)
                }
            }
            sink.onConfig(curCodecType, csd0, csd1, w, h)
        } catch (t: Throwable) {
            sink.onLog("读取编码参数失败: " + t)
        }
    }

    /* ---------------- 虚拟屏（隐藏 API，全反射） ---------------- */

    private fun createDisplay(surface: Surface, w: Int, h: Int): Boolean {
        // Android 14 起 SurfaceControl.createDisplay 被移除了，改走 DisplayManager 的隐藏接口
        if (createViaDisplayManager(surface, w, h)) return true
        if (createViaSurfaceControl(surface, w, h)) return true
        sink.onLog("虚拟屏创建失败（本机系统接口与已知签名都不匹配）")
        return false
    }

    /**
     * 主路径：DisplayManager.createVirtualDisplay(name, w, h, dpi, surface, flags, callback, handler)。
     * 隐藏 API，需要 CAPTURE_VIDEO_OUTPUT 级别的权限——root 进程可以过。
     * AUTO_MIRROR 让它跟随默认显示器；PUBLIC 让合成器把它当普通显示器。
     */
    private fun createViaDisplayManager(surface: Surface, w: Int, h: Int): Boolean {
        try {
            val ctx = ActivityThreadHolder.context()
            if (ctx == null) {
                sink.onLog("拿不到系统 Context，虚拟屏不可用")
                return false
            }
            val dm = ctx.getSystemService(android.content.Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
            if (dm == null) return false

            var dpi = 160
            try {
                val metrics = android.util.DisplayMetrics()
                dm.getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
                if (metrics.densityDpi > 0) dpi = metrics.densityDpi
            } catch (ignored: Throwable) {
            }

            val flags = 0x10 /* AUTO_MIRROR */ or 0x1 /* PUBLIC */
            Class.forName("android.hardware.display.VirtualDisplay")
            val cbCls = Class.forName("android.hardware.display.VirtualDisplay\$Callback")
            var vd: Any? = null
            try {
                val m = android.hardware.display.DisplayManager::class.java.getMethod(
                    "createVirtualDisplay", String::class.java, Int::class.java, Int::class.java, Int::class.java,
                    Surface::class.java, Int::class.java, cbCls, android.os.Handler::class.java
                )
                vd = m.invoke(dm, "vanta", w, h, dpi, surface, flags, null, null)
            } catch (e1: NoSuchMethodException) {
                try {
                    val m = android.hardware.display.DisplayManager::class.java.getMethod(
                        "createVirtualDisplay", String::class.java, Int::class.java, Int::class.java, Int::class.java,
                        Surface::class.java, Int::class.java
                    )
                    vd = m.invoke(dm, "vanta", w, h, dpi, surface, flags)
                } catch (e2: NoSuchMethodException) {
                    val m = android.hardware.display.DisplayManager::class.java.getMethod(
                        "createVirtualDisplay", String::class.java, Int::class.java, Int::class.java, Int::class.java, Surface::class.java
                    )
                    vd = m.invoke(dm, "vanta", w, h, dpi, surface)
                }
            }
            if (vd == null) {
                sink.onLog("createVirtualDisplay 返回空")
                return false
            }
            virtualDisplay = vd
            sink.onLog("虚拟屏已就绪（DisplayManager " + w + "x" + h + " 镜像）")
            return true
        } catch (t: Throwable) {
            sink.onLog("DisplayManager 虚拟屏失败: " + t)
            return false
        }
    }

    /** 老设备路径（Android 13 及以前）：SurfaceControl.createDisplay + Transaction。 */
    private fun createViaSurfaceControl(surface: Surface, w: Int, h: Int): Boolean {
        try {
            val token = newDisplayToken() ?: return false
            attachDisplaySurface(token, surface, w, h)
            displayToken = token
            sink.onLog("虚拟屏已就绪（SurfaceControl）")
            return true
        } catch (t: Throwable) {
            sink.onLog("SurfaceControl 虚拟屏不可用: " + t)
            return false
        }
    }

    @Throws(Exception::class)
    private fun newDisplayToken(): IBinder? {
        val m = SurfaceControl::class.java.getDeclaredMethod("createDisplay", String::class.java, Boolean::class.java)
        m.isAccessible = true
        val o = m.invoke(null, "vanta", false)
        return if (o is IBinder) o else null
    }

    private fun attachDisplaySurface(token: IBinder, surface: Surface, w: Int, h: Int) {
        val sw = if (screenW > 0) screenW else w
        val sh = if (screenH > 0) screenH else h
        try {
            // Android 10+：SurfaceControl.Transaction
            val txnCls = Class.forName("android.view.SurfaceControl\$Transaction")
            val txn = txnCls.getConstructor().newInstance()
            callTxn(txnCls, txn, "setDisplaySurface", IBinder::class.java, Surface::class.java, token, surface)
            try {
                callTxn(txnCls, txn, "setDisplayProjection", IBinder::class.java, Int::class.java, Rect::class.java, Rect::class.java,
                    token, 0, Rect(0, 0, sw, sh), Rect(0, 0, w, h))
            } catch (ignored: Throwable) {
            }
            try {
                callTxn(txnCls, txn, "setDisplayLayerStack", IBinder::class.java, Int::class.java, token, 0)
            } catch (ignored: Throwable) {
            }
            try {
                callTxn(txnCls, txn, "setDisplayPowerMode", IBinder::class.java, Int::class.java, token, 2 /* SCREEN_ON */)
            } catch (ignored: Throwable) {
            }
            txnCls.getMethod("apply").invoke(txn)
            sink.onLog("虚拟屏投影 " + sw + "x" + sh + " -> " + w + "x" + h)
        } catch (e: Throwable) {
            // 老版本：静态方法 + openTransaction。整段包在 try 里，失败就记日志放弃。
            try {
                val open = SurfaceControl::class.java.getDeclaredMethod("openTransaction")
                open.isAccessible = true
                open.invoke(null)
                try {
                    val m = SurfaceControl::class.java.getDeclaredMethod("setDisplaySurface", IBinder::class.java, Surface::class.java)
                    m.isAccessible = true
                    m.invoke(null, token, surface)
                    val p = SurfaceControl::class.java.getDeclaredMethod("setDisplayProjection",
                        IBinder::class.java, Int::class.java, Rect::class.java, Rect::class.java)
                    p.isAccessible = true
                    p.invoke(null, token, 0, Rect(0, 0, sw, sh), Rect(0, 0, w, h))
                    val ls = SurfaceControl::class.java.getDeclaredMethod("setDisplayLayerStack", IBinder::class.java, Int::class.java)
                    ls.isAccessible = true
                    ls.invoke(null, token, 0)
                } finally {
                    try {
                        val close = SurfaceControl::class.java.getDeclaredMethod("closeTransaction")
                        close.isAccessible = true
                        close.invoke(null)
                    } catch (ignored: Throwable) {
                    }
                }
                sink.onLog("虚拟屏投影（旧接口）" + sw + "x" + sh + " -> " + w + "x" + h)
            } catch (e2: Throwable) {
                sink.onLog("虚拟屏投影失败: " + e2)
            }
        }
    }

    @Throws(Exception::class)
    private fun callTxn(txnCls: Class<*>, txn: Any?, name: String,
                        a1: Class<*>, a2: Class<*>, v1: Any?, v2: Any?) {
        val m = txnCls.getMethod(name, a1, a2)
        m.invoke(txn, v1, v2)
    }

    @Throws(Exception::class)
    private fun callTxn(txnCls: Class<*>, txn: Any?, name: String, a1: Class<*>, a2: Class<*>,
                        a3: Class<*>, a4: Class<*>, v1: Any?, v2: Any?, v3: Any?, v4: Any?) {
        val m = txnCls.getMethod(name, a1, a2, a3, a4)
        m.invoke(txn, v1, v2, v3, v4)
    }

    private fun releaseAll() {
        val vd = virtualDisplay
        virtualDisplay = null
        if (vd != null) {
            try {
                vd.javaClass.getMethod("release").invoke(vd)
            } catch (ignored: Throwable) {
            }
        }
        val token = displayToken
        displayToken = null
        if (token != null) {
            try {
                val m = SurfaceControl::class.java.getDeclaredMethod("destroyDisplay", IBinder::class.java)
                m.isAccessible = true
                m.invoke(null, token)
            } catch (ignored: Throwable) {
            }
        }
        synchronized(codecLock) {
            val c = codec
            codec = null
            if (c != null) {
                try {
                    c.stop()
                } catch (ignored: Throwable) {
                }
                try {
                    c.release()
                } catch (ignored: Throwable) {
                }
            }
            val s = inputSurface
            inputSurface = null
            if (s != null) {
                try {
                    s.release()
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    /** 监视屏幕尺寸变化（旋转），尺寸一变就重建编码器。 */
    private fun watch() {
        var lastW = 0
        var lastH = 0
        while (running) {
            try {
                Thread.sleep(1000L)
            } catch (e: InterruptedException) {
                return
            }
            val size = screenSize()
            if (size[0] > 0 && size[1] > 0) {
                if (lastW == 0) {
                    lastW = size[0]
                    lastH = size[1]
                } else if (size[0] != lastW || size[1] != lastH) {
                    lastW = size[0]
                    lastH = size[1]
                    sink.onLog("屏幕尺寸变化 " + lastW + "x" + lastH + "，重建采集")
                    restartPending = true
                }
            }
        }
    }

    private fun screenSize(): IntArray {
        try {
            val ctx = ActivityThreadHolder.context() ?: return intArrayOf(screenW, screenH)
            val dm = ctx.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            val p = android.graphics.Point()
            d.getRealSize(p)
            screenW = p.x
            screenH = p.y
            return intArrayOf(p.x, p.y)
        } catch (t: Throwable) {
            return intArrayOf(screenW, screenH)
        }
    }
}
