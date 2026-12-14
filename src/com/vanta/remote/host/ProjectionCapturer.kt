package com.vanta.remote.host

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.vanta.remote.net.Proto
import java.util.ArrayList
import java.util.Arrays

/**
 * 被控端「免 root」屏幕采集：MediaProjection 授权 -> VirtualDisplay 镜像 -> MediaCodec 硬编 H.264 / H.265。
 *
 * 和 root 侧的 ScreenEncoder 相比，差别只在虚拟屏怎么来：
 *  - root 进程反射 SurfaceControl 隐藏接口，自己造一个显示器；
 *  - 普通 app 走用户授权：MediaProjectionManager.createScreenCaptureIntent() 拿到
 *    MediaProjection，再 createVirtualDisplay()，不需要任何系统权限。
 *
 * 输出的码流与控制端协议对齐：
 *  - onConfig(codec, csd0, csd1, w, h)：对应 T_VIDEO_CONFIG，csd 只回调一次；
 *  - onFrame(avcc, ptsUs, keyframe)：MediaCodec 输出缓冲里的 AVCC 负载（4 字节长度前缀）
 *    原样透传，对应 T_VIDEO_DATA 的 payload，这里不做 Annex-B 转换。
 *
 * 线程模型：start() 里同步建链（编码器 configure + 虚拟屏，几十毫秒，请在后台线程调用），
 * 建好之后所有阻塞的 dequeueOutputBuffer 都跑在 "fy-proj-encode" 这条线程上，UI 线程不参与。
 * （Android 14+ 还要求调用 getMediaProjection 之前先有 mediaProjection 类型的前台服务，
 *  那部分由调用方负责，本类只消费已经拿到的 MediaProjection。）
 */
class ProjectionCapturer(
    private val ctx: Context,
    private val sink: Sink,
    initialBitrate: Int,
    initialCodec: Int
) {

    interface Sink {
        fun onConfig(codec: Int, csd0: ByteArray, csd1: ByteArray, width: Int, height: Int)

        fun onFrame(avcc: ByteArray, ptsUs: Long, keyframe: Boolean)

        fun onLog(msg: String)
    }

    companion object {
        /** 编码器要求的档位范围，两边都夹一下，避免除零 / 尺寸离谱。 */
        private const val MIN_DIVISOR = 1
        private const val MAX_DIVISOR = 4

        private const val DEFAULT_BITRATE = 8000000
        private const val DEFAULT_WIDTH = 1080
        private const val DEFAULT_HEIGHT = 1920
        private const val FRAME_RATE = 30
        private const val I_FRAME_INTERVAL = 1

        /** 采集线程名，出问题时便于在看日志 / dump 线程栈时定位。 */
        private const val THREAD_NAME = "fy-proj-encode"
        private const val VIRTUAL_DISPLAY_NAME = "fy-proj"
    }

    /* 调用方最初请求的编码格式：HEVC 回退成 AVC 之后，重建时仍按原请求判断一次。 */
    private val preferredCodec = if (initialCodec == Proto.CODEC_HEVC) Proto.CODEC_HEVC else Proto.CODEC_AVC

    @Volatile
    private var curCodecType = preferredCodec
    @Volatile
    private var curBitrate = if (initialBitrate <= 0) DEFAULT_BITRATE else initialBitrate
    @Volatile
    private var curDivisor = MIN_DIVISOR

    /** 实际送进编码器 / 虚拟屏的尺寸（按 divisor 缩小并取偶数）。 */
    @Volatile
    private var encW = 0
    @Volatile
    private var encH = 0

    @Volatile
    private var running = false

    /** 画质档位（divisor）变化：采集线程看到后先彻底释放旧 display/codec，再按新尺寸重建。 */
    @Volatile
    private var restartPending = false
    @Volatile
    private var keyframePending = false

    @Volatile
    private var configSent = false
    @Volatile
    private var csdWarned = false
    @Volatile
    private var hevcFallbackLogged = false

    /* 编码器 / 虚拟屏 / 输入 Surface，只在采集线程和 stop() 之间共享，用 lock 保护发布和释放。 */
    private val lock = Any()
    @Volatile
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var projection: MediaProjection? = null
    private var thread: Thread? = null

    /**
     * 采集代次。每次 start()/stop() 都会 +1，采集线程只认自己那一代：
     * 这样即使 stop() 之后马上 start()（新线程已起、旧线程还没退出），旧线程也不会
     * 继续排空旧的编码器、更不会把新编码器当成自己的释放掉。
     */
    @Volatile
    private var generation = 0

    /** 授权被系统收回时会走 onStop，这里把采集整个停掉。 */
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            sink.onLog("投屏授权已结束，停止屏幕采集")
            stop()
        }
    }

    fun isRunning(): Boolean {
        return running
    }

    fun width(): Int {
        return encW
    }

    fun height(): Int {
        return encH
    }

    /**
     * 启动采集：建编码器 + 虚拟屏 + 读线程。失败返回 false 并 onLog。
     *
     * 建链是同步的（为了能准确返回成败），请在后台线程调用；已在运行时直接返回 true。
     */
    fun start(projection: MediaProjection): Boolean {
        var gen = 0
        synchronized(lock) {
            if (running) {
                sink.onLog("屏幕采集已在运行，忽略重复启动")
                return true
            }
            generation++
            gen = generation
            this.projection = projection
            // 先置 running：建链过程中若被并发 stop() 打断，由 stop() 负责收掉半成品
            running = true
            if (!setup()) {
                running = false
                this.projection = null
                releaseAll()
                return false
            }
        }
        // 建链期间被 stop() 打断（授权失效等），资源已经由 stop() 释放
        if (generation != gen) return false
        try {
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        } catch (t: Throwable) {
            sink.onLog("注册投屏回调失败: " + t)
        }
        try {
            val t = Thread(Runnable { drainLoop(gen) }, THREAD_NAME)
            t.isDaemon = true
            thread = t
            t.start()
        } catch (t2: Throwable) {
            sink.onLog("启动采集线程失败: " + t2)
            synchronized(lock) {
                if (generation == gen) {
                    running = false
                    thread = null
                    unregisterProjectionCallback()
                    releaseAll()
                }
            }
            return false
        }
        return true
    }

    fun stop() {
        val wasRunning = running
        running = false
        synchronized(lock) {
            generation++
        }
        restartPending = false
        keyframePending = false
        val t = thread
        thread = null
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            // 主线程（投屏失效回调可能落在主线程）不等待，避免卡 UI；采集线程退出时会自己释放。
            if (!isMainThread()) {
                try {
                    t.join(500L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        unregisterProjectionCallback()
        releaseAll()
        projection = null
        if (wasRunning) sink.onLog("屏幕采集已停止")
    }

    /**
     * 运行中调整画质。
     *
     *  - divisor 不变：只改码率，优先在线 setParameters（API 19+，minSdk 24 一定可用）；
     *    在线改失败才让采集线程重建编码器。
     *  - divisor 变化：编码尺寸必须跟着变，虚拟屏也得按新尺寸重建。这里只置 restartPending，
     *    由采集线程在安全点先 release 旧 display / codec / inputSurface，再整体重建，
     *    避免两个线程同时碰 MediaCodec 造成的黑屏或卡死。
     */
    fun setQuality(bitrate: Int, divisor: Int) {
        val newBitrate = if (bitrate > 0) bitrate else curBitrate
        val newDivisor = if (divisor < MIN_DIVISOR) MIN_DIVISOR else if (divisor > MAX_DIVISOR) MAX_DIVISOR else divisor
        val divisorChanged = newDivisor != curDivisor
        curBitrate = newBitrate
        curDivisor = newDivisor
        if (!running) return
        if (divisorChanged) {
            restartPending = true
            sink.onLog("画质切换：分频 1/" + newDivisor + "，" + (newBitrate / 1000) + " kbps，重建虚拟屏")
            return
        }
        if (!applyBitrateLive()) {
            restartPending = true
            sink.onLog("在线改码率失败，改为重建编码器")
        }
    }

    /** 请求立即出一个 IDR（控制端重建解码器后调用）。 */
    fun requestKeyframe() {
        val c = codec
        if (c == null) {
            // 采集还没就绪，让采集线程起来后补发一次
            keyframePending = true
            return
        }
        applyKeyframe(c)
    }

    /* ---------------- 建链 / 拆链 ---------------- */

    /**
     * 建编码器 + 输入 Surface + 虚拟屏。成功返回 true。
     * 失败时把本次已经建好的半成品全部释放，不留垃圾。
     */
    private fun setup(): Boolean {
        val size = encodeSize()
        // 建链期间如果 stop() 动了代次，说明这次建链已经作废：不再发布资源
        val gen = generation
        val w = size[0]
        val h = size[1]
        var c: MediaCodec? = null
        var s: Surface? = null
        var vd: VirtualDisplay? = null
        try {
            c = newEncoder() // 内部可能把 curCodecType 回退成 AVC
            val mime = Proto.mimeOf(curCodecType)
            val fmt = MediaFormat.createVideoFormat(mime, w, h)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, curBitrate)
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
            try {
                fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            } catch (ignored: Throwable) {
                // 个别老编码器不认 VBR，保持默认即可
            }

            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            s = c.createInputSurface()
            c.start()

            val p = projection
            if (p == null) throw IllegalStateException("投屏授权已失效")
            vd = p.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME, w, h, screenDpi(),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                s, null, Handler(Looper.getMainLooper())
            )
            if (vd == null) throw IllegalStateException("createVirtualDisplay 返回空")

            synchronized(lock) {
                if (generation != gen) throw IllegalStateException("采集已被停止")
                codec = c
                inputSurface = s
                virtualDisplay = vd
                encW = w
                encH = h
                configSent = false
                csdWarned = false
            }
            sink.onLog("屏幕采集启动 " + Proto.codecName(curCodecType) + " " + w + "x" + h
                    + " @" + (curBitrate / 1000) + " kbps")
            // 建链窗口内可能刚好有人改了码率，这里补一次
            applyBitrateLive()
            return true
        } catch (t: Throwable) {
            sink.onLog("屏幕采集启动失败: " + t)
            if (vd != null) {
                try {
                    vd.release()
                } catch (ignored: Throwable) {
                }
            }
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
            if (s != null) {
                try {
                    s.release()
                } catch (ignored: Throwable) {
                }
            }
            return false
        }
    }

    /** 释放 display / codec / inputSurface。幂等，重复调用安全。 */
    private fun releaseAll() {
        var vd: VirtualDisplay? = null
        var c: MediaCodec? = null
        var s: Surface? = null
        synchronized(lock) {
            vd = virtualDisplay
            virtualDisplay = null
            c = codec
            codec = null
            s = inputSurface
            inputSurface = null
        }
        // 先拆虚拟屏（停止往 Surface 上合成），再停编码器，最后放 Surface，顺序和 root 侧一致
        if (vd != null) {
            try {
                vd.release()
            } catch (ignored: Throwable) {
            }
        }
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
        if (s != null) {
            try {
                s.release()
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun unregisterProjectionCallback() {
        val p = projection
        if (p == null) return
        try {
            p.unregisterCallback(projectionCallback)
        } catch (ignored: Throwable) {
        }
    }

    /* ---------------- 采集线程 ---------------- */

    /** 采集线程只在「还在运行」且「代次没被别人动过」时干活，旧的线程不会被新会话误用。 */
    private fun active(gen: Int): Boolean {
        return running && generation == gen
    }

    private fun drainLoop(gen: Int) {
        var failures = 0
        while (active(gen)) {
            try {
                val c = codec
                if (c == null) {
                    if (!setup()) break
                    continue
                }
                drain(c, gen)
                failures = 0
            } catch (t: Throwable) {
                if (active(gen) && !restartPending) {
                    failures++
                    sink.onLog("采集循环异常(" + failures + "): " + t)
                }
            }
            if (!active(gen)) break

            val restarting = restartPending
            // 无论是画质切换还是编码器异常，都先把旧 display/codec 全释放干净再重建
            releaseAll()
            if (!restarting) {
                failures++
                val wait = if (failures > 2) 800L else 300L
                try {
                    Thread.sleep(wait)
                } catch (e: InterruptedException) {
                    break
                }
            }
            if (!active(gen)) break
            // 必须在重建前清掉标记，否则新编码器一进 drain() 就又会退出，形成重建死循环
            restartPending = false
            if (!setup()) break
        }
        // 只有还是自己这一代时才收尾，避免把后来者的资源释放掉
        if (generation == gen) {
            running = false
            releaseAll()
        }
        sink.onLog("屏幕采集线程退出")
    }

    /** 排空编码器输出，直到 stop / 需要重建 / 编码器出错。 */
    private fun drain(c: MediaCodec, gen: Int) {
        val info = MediaCodec.BufferInfo()
        while (active(gen) && !restartPending) {
            if (keyframePending) {
                keyframePending = false
                applyKeyframe(c)
            }
            val idx: Int
            try {
                idx = c.dequeueOutputBuffer(info, 10000L)
            } catch (t: Throwable) {
                sink.onLog("读取编码数据失败: " + t)
                return
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emitConfig(c.outputFormat)
                continue
            }
            if (idx < 0) continue // INFO_TRY_AGAIN_LATER 等
            try {
                val buf = c.getOutputBuffer(idx)
                if (buf != null && info.size > 0) {
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isConfig) {
                        // 编码器默认输出 AVCC 布局（4 字节长度前缀），控制端按同样布局解复用，直接透传
                        val data = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.get(data, 0, info.size)
                        val key = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        try {
                            sink.onFrame(data, info.presentationTimeUs, key)
                        } catch (t: Throwable) {
                            sink.onLog("回调视频帧失败: " + t)
                        }
                    }
                }
            } catch (t: Throwable) {
                sink.onLog("取编码帧失败: " + t)
            } finally {
                try {
                    c.releaseOutputBuffer(idx, false)
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    /* ---------------- csd ---------------- */

    /** output format 变化时读 csd-0 / csd-1，只回调一次 onConfig。 */
    private fun emitConfig(f: MediaFormat) {
        if (configSent) return
        var csd0 = readCsd(f, "csd-0")
        var csd1 = readCsd(f, "csd-1")
        if (csd0 == null || csd0.isEmpty()) {
            if (!csdWarned) {
                csdWarned = true
                sink.onLog("编码器未给出 csd-0，控制端可能无法解码")
            }
            return
        }
        if (curCodecType == Proto.CODEC_AVC && (csd1 == null || csd1.isEmpty())) {
            // H.264 常常只有 csd-0，里面是 SPS+PPS 用起始码拼在一起，按 Annex-B 拆开：
            // SPS 给 csd-0、PPS 给 csd-1（控制端只对 AVC 单独设 csd-1）。
            // H.265 不拆：协议约定 HEVC 的 csd-0 就是 VPS+SPS+PPS，控制端也只读 csd-0。
            val parts = splitAnnexB(csd0)
            if (parts != null) {
                csd0 = parts[0]
                csd1 = parts[1]
            } else {
                csd1 = ByteArray(0)
            }
        }
        if (csd1 == null) csd1 = ByteArray(0)
        configSent = true
        try {
            sink.onConfig(curCodecType, csd0, csd1, encW, encH)
        } catch (t: Throwable) {
            sink.onLog("回调编码配置失败: " + t)
        }
    }

    private fun readCsd(f: MediaFormat, key: String): ByteArray? {
        try {
            if (!f.containsKey(key)) return null
            val b = f.getByteBuffer(key) ?: return null
            if (!b.hasRemaining()) return null
            val out = ByteArray(b.remaining())
            b.get(out)
            return out
        } catch (t: Throwable) {
            return null
        }
    }

    /**
     * 把 Annex-B 拼起来的 csd-0 拆成 SPS / PPS 两段（都保留起始码）。
     * 拆不出来（没有两个 NAL、或不是 SPS+PPS）返回 null。
     */
    private fun splitAnnexB(data: ByteArray): Array<ByteArray>? {
        val starts = ArrayList<Int>(4)
        var i = 0
        while (i + 3 <= data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                var s = i
                // 4 字节起始码 00 00 00 01：把前面那个 0 也算进来
                if (s > 0 && data[s - 1].toInt() == 0) s--
                starts.add(s)
                i += 3
            } else {
                i++
            }
        }
        if (starts.size < 2) return null
        if (starts[0] != 0) return null
        val second = starts[1]
        val firstHdr = starts[0] + startCodeLength(data, starts[0])
        val secondHdr = second + startCodeLength(data, second)
        if (firstHdr >= data.size || secondHdr >= data.size) return null
        // H.264: SPS = 7，PPS = 8；不是这两个就说明布局和预期不同，别乱拆
        if ((data[firstHdr].toInt() and 0x1F) != 7) return null
        if ((data[secondHdr].toInt() and 0x1F) != 8) return null
        // 只到第二个 NAL 结束（后面如果还有 SEI 之类，不塞进 csd-1）
        val end = if (starts.size >= 3) starts[2] else data.size
        if (end - second < 4) return null
        val sps = Arrays.copyOfRange(data, 0, second)
        val pps = Arrays.copyOfRange(data, second, end)
        return arrayOf(sps, pps)
    }

    private fun startCodeLength(data: ByteArray, at: Int): Int {
        if (at + 3 < data.size && data[at + 3].toInt() == 1) return 4
        return 3
    }

    /* ---------------- 编码器选择 / 参数 ---------------- */

    /** 有硬件 HEVC 编码器才用 H.265，否则回退 H.264（软编 H.265 跑不动实时画面）。 */
    private fun newEncoder(): MediaCodec {
        resolveCodec()
        try {
            return MediaCodec.createEncoderByType(Proto.mimeOf(curCodecType))
        } catch (t: Throwable) {
            if (curCodecType != Proto.CODEC_HEVC) throw t
            sink.onLog("H.265 编码器不可用，回退 H.264: " + t)
            curCodecType = Proto.CODEC_AVC
            return MediaCodec.createEncoderByType(Proto.mimeOf(Proto.CODEC_AVC))
        }
    }

    private fun resolveCodec() {
        if (preferredCodec == Proto.CODEC_HEVC) {
            if (hasHardwareHevcEncoder()) {
                curCodecType = Proto.CODEC_HEVC
                return
            }
            if (!hevcFallbackLogged) {
                hevcFallbackLogged = true
                sink.onLog("本机没有 H.265 硬件编码器，回退 H.264")
            }
        }
        curCodecType = Proto.CODEC_AVC
    }

    private fun hasHardwareHevcEncoder(): Boolean {
        try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val infos = list.codecInfos
            for (info in infos) {
                if (!info.isEncoder) continue
                var supportsHevc = false
                val types = info.supportedTypes
                for (t in types) {
                    if (t.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true)) {
                        supportsHevc = true
                        break
                    }
                }
                if (!supportsHevc) continue
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    var soft = false
                    try {
                        soft = info.isSoftwareOnly
                    } catch (ignored: Throwable) {
                        soft = false
                    }
                    if (soft) continue
                }
                return true
            }
        } catch (t: Throwable) {
            sink.onLog("枚举编码器失败: " + t)
        }
        return false
    }

    private fun applyBitrateLive(): Boolean {
        val c = codec ?: return false
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, curBitrate)
            c.setParameters(b)
            return true
        } catch (t: Throwable) {
            sink.onLog("调整码率失败: " + t)
            return false
        }
    }

    private fun applyKeyframe(c: MediaCodec) {
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            c.setParameters(b)
        } catch (t: Throwable) {
            sink.onLog("请求关键帧失败: " + t)
        }
    }

    /* ---------------- 尺寸 ---------------- */

    /**
     * 编码尺寸 = 屏幕尺寸按 divisor 整除缩小，取偶数。
     * 屏幕宽高拿不到（0）时回退 1080x1920。
     */
    private fun encodeSize(): IntArray {
        val d = if (curDivisor < MIN_DIVISOR) MIN_DIVISOR else if (curDivisor > MAX_DIVISOR) MAX_DIVISOR else curDivisor
        var sw = 0
        var sh = 0
        try {
            val m = ctx.resources.displayMetrics
            sw = m.widthPixels
            sh = m.heightPixels
        } catch (ignored: Throwable) {
        }
        if (sw <= 0 || sh <= 0) {
            sw = DEFAULT_WIDTH
            sh = DEFAULT_HEIGHT
        }
        var w = sw / d
        var h = sh / d
        // 编码器普遍要求偶数尺寸
        if ((w and 1) != 0) w--
        if ((h and 1) != 0) h--
        if (w < 16) w = 16
        if (h < 16) h = 16
        return intArrayOf(w, h)
    }

    private fun screenDpi(): Int {
        try {
            val dpi = ctx.resources.displayMetrics.densityDpi
            if (dpi > 0) return dpi
        } catch (ignored: Throwable) {
        }
        return 160
    }

    private fun isMainThread(): Boolean {
        val main = Looper.getMainLooper()
        return main != null && Looper.myLooper() === main
    }
}
