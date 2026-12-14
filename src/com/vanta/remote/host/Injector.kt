package com.vanta.remote.host

import android.content.Context

import com.vanta.remote.net.Link
import com.vanta.remote.net.Proto

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * App 侧的「根代理通道」。
 *
 * 优先：用 su 拉起 root 子进程（app_process + RootAgent），通过 127.0.0.1 回连，
 *      用它做精确多点触摸、按键、虚拟屏采集（H.264/H.265）、音频采集、文件读取。
 * 兜底：拿不到 root 代理时，触摸退化成 `input tap/swipe`，画面退化成 screenrecord（仅 H.264），
 *      音频与反向拉文件不可用。
 */
class Injector(private val log: Log) {

    interface Log {
        fun log(s: String)
    }

    /** 根代理回传的媒体/文件事件。全部在代理读线程上回调，实现方自己切主线程。 */
    interface Listener {
        fun onAgentVideoConfig(codec: Int, csd0: ByteArray, csd1: ByteArray, width: Int, height: Int)

        fun onAgentVideoFrame(annexb: ByteArray, ptsUs: Long, keyframe: Boolean)

        fun onAgentAudioConfig(sampleRate: Int, channels: Int, asc: ByteArray)

        fun onAgentAudioFrame(frame: ByteArray, ptsUs: Long)

        fun onAgentJpegFrame(jpeg: ByteArray, width: Int, height: Int, ptsUs: Long)

        fun onAgentFileList(path: String, entries: List<Entry>)

        fun onAgentPullBegin(name: String, size: Long)

        fun onAgentPullChunk(data: ByteArray)

        fun onAgentPullEnd()

        fun onAgentPullError(msg: String)

        fun onAgentLog(msg: String)
    }

    /** 文件列表项。 */
    class Entry internal constructor(
        @JvmField val name: String,
        @JvmField val size: Long,
        @JvmField val dir: Boolean
    )

    private var proc: Process? = null
    private var socket: Socket? = null
    @Volatile
    private var link: Link? = null
    @Volatile
    private var ready: Boolean = false
    @Volatile
    private var fallback: Boolean = false
    @Volatile
    private var closed: Boolean = false
    @Volatile
    private var listener: Listener? = null

    private var reader: Thread? = null

    private val bg: ExecutorService = Executors.newSingleThreadExecutor()

    // ---- 兜底手势状态 ----
    private var down: Boolean = false
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var downAt: Long = 0

    /** 根代理拿不到、但用户开了无障碍服务时，触摸/按键改走它 */
    @Volatile
    private var acc: Boolean = false

    fun setListener(l: Listener?) {
        this.listener = l
    }

    fun isReady(): Boolean {
        return ready
    }

    fun isFallback(): Boolean {
        return fallback
    }

    /** 当前注入方式，给界面显示用 */
    fun modeLabel(): String {
        if (ready) return "root 代理"
        if (acc || VantaAccessibilityService.live != null) return "无障碍（免 root）"
        return "shell input"
    }

    /** 启动根代理；失败则设置 fallback 并以 false 返回。 */
    fun start(ctx: Context): Boolean {
        var ss: ServerSocket? = null
        try {
            if (forceRootless(ctx)) {
                throw IOException("调试开关 vanta_force_rootless=1，跳过 root 代理")
            }
            killStaleAgents()
            val apk = ctx.packageCodePath
            val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            ss = server
            server.soTimeout = 25000
            val port = server.localPort
            val cmd = "CLASSPATH=" + apk +
                    " exec app_process /system/bin com.vanta.remote.root.RootAgent " + port
            val p = RootShell.get().exec(cmd)
            proc = p
            drainErr(p)
            val s = server.accept()
            socket = s
            s.tcpNoDelay = true
            val l = Link(s)
            l.setTimeout(8000)
            l.read() // 代理就绪握手
            l.setTimeout(0)
            link = l
            ready = true
            log.log("根代理就绪（root app_process）")
            startReader(l)
            return true
        } catch (t: Throwable) {
            if (com.vanta.remote.host.VantaAccessibilityService.live != null) {
                acc = true
                log.log("根代理不可用，改走无障碍注入（免 root / 免 ADB）")
            } else {
                log.log("根代理启动失败: " + t + "；触摸退化为 input 命令，画面退化为 screenrecord")
            }
            fallback = true
            ready = false
            return false
        } finally {
            try {
                ss?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** 测试用：`settings put global vanta_force_rootless 1` 可以强制走免 root 通道。 */
    private fun forceRootless(ctx: Context): Boolean {
        try {
            return android.provider.Settings.Global.getInt(
                    ctx.contentResolver, "vanta_force_rootless", 0) == 1
        } catch (_: Throwable) {
            return false
        }
    }

    private fun startReader(l: Link) {
        val t = Thread(Runnable { readLoop(l) }, "fy-agent-read")
        t.isDaemon = true
        reader = t
        t.start()
    }

    private fun readLoop(l: Link) {
        try {
            while (!closed) {
                val f = l.read()
                val r = Link.R(f.data)
                val ls = listener
                when (f.type) {
                    Proto.T_VIDEO_CONFIG -> {
                        val codec = r.i()
                        val w = r.i()
                        val h = r.i()
                        r.i() // rotation，由 App 侧自己取
                        val csd0 = r.bytes()
                        val csd1 = r.bytes()
                        ls?.onAgentVideoConfig(codec, csd0, csd1, w, h)
                    }
                    Proto.T_VIDEO_DATA -> {
                        val pts = r.l()
                        val flags = r.i()
                        val au = r.bytes()
                        ls?.onAgentVideoFrame(au, pts, (flags and 1) != 0)
                    }
                    Proto.T_AUDIO_CONFIG -> {
                        val sr = r.i()
                        val ch = r.i()
                        val asc = r.bytes()
                        ls?.onAgentAudioConfig(sr, ch, asc)
                    }
                    Proto.T_JPEG_FRAME -> {
                        val w = r.i()
                        val h = r.i()
                        val pts = r.l()
                        val jpeg = r.bytes()
                        ls?.onAgentJpegFrame(jpeg, w, h, pts)
                    }
                    Proto.T_AUDIO_DATA -> {
                        val pts = r.l()
                        val frame = r.bytes()
                        ls?.onAgentAudioFrame(frame, pts)
                    }
                    Proto.T_FILE_LIST_RESP -> {
                        val path = r.utf()
                        val n = r.i()
                        val list = ArrayList<Entry>(n)
                        for (i in 0 until n) {
                            val name = r.utf()
                            val size = r.l()
                            val dir = (r.i() and 1) != 0
                            list.add(Entry(name, size, dir))
                        }
                        ls?.onAgentFileList(path, list)
                    }
                    Proto.T_FILE_PULL_BEGIN -> {
                        ls?.onAgentPullBegin(r.utf(), r.l())
                    }
                    Proto.T_FILE_PULL_CHUNK -> {
                        // 裸字节块：长度就是帧长
                        ls?.onAgentPullChunk(f.data)
                    }
                    Proto.T_FILE_PULL_END -> {
                        ls?.onAgentPullEnd()
                    }
                    Proto.T_FILE_PULL_ERR -> {
                        ls?.onAgentPullError(r.utf())
                    }
                    Proto.T_LOG -> {
                        ls?.onAgentLog(r.utf())
                    }
                    Proto.T_PONG -> {
                    }
                    else -> {
                    }
                }
            }
        } catch (t: Throwable) {
            if (!closed) {
                ready = false
                log.log("根代理通道断开: " + t.message)
            }
        }
    }

    private fun drainErr(p: Process) {
        Thread(Runnable {
            try {
                val r = BufferedReader(InputStreamReader(p.errorStream, "UTF-8"))
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.trim().isNotEmpty()) log.log("agent: " + line)
                }
            } catch (_: Throwable) {
            }
        }, "fy-agent-err").apply { isDaemon = true }.start()
    }

    private fun send(type: Int, payload: ByteArray) {
        val l = link ?: return
        try {
            l.send(type, payload)
        } catch (e: IOException) {
            ready = false
            fallback = true
            log.log("根代理通道断开: " + e.message + "，触摸退化 input 模式")
        }
    }

    /* ---------------- 采集控制 ---------------- */

    /** 让代理开始虚拟屏采集。codec: Proto.CODEC_AVC / CODEC_HEVC。 */
    fun startVideo(codec: Int, width: Int, height: Int, bitrate: Int): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.i(codec).i(width).i(height).i(bitrate)
        send(Proto.T_VIDEO_START, w.toByteArray())
        return true
    }

    fun stopVideo() {
        if (!ready) return
        send(Proto.T_VIDEO_STOP, ByteArray(0))
    }

    /** 会话中调画质：码率即时生效，分频会重建虚拟屏。 */
    fun setQuality(bitrate: Int, divisor: Int): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.i(bitrate).i(divisor)
        send(Proto.T_QUALITY, w.toByteArray())
        return true
    }

    fun requestKeyframe() {
        if (!ready) return
        send(Proto.T_REQ_KEY, ByteArray(0))
    }

    fun startAudio(sampleRate: Int, channels: Int): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.i(sampleRate).i(channels)
        send(Proto.T_AUDIO_START, w.toByteArray())
        return true
    }

    /** 让代理开始 JPEG 抓屏（给 PC 客户端这类没有硬件解码能力的对端）。 */
    fun startJpeg(width: Int, height: Int, quality: Int, fps: Int): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.i(width).i(height).i(quality).i(fps)
        send(Proto.T_JPEG_START, w.toByteArray())
        return true
    }

    fun stopJpeg() {
        if (!ready) return
        send(Proto.T_JPEG_STOP, ByteArray(0))
    }

    fun stopAudio() {
        if (!ready) return
        send(Proto.T_AUDIO_STOP, ByteArray(0))
    }

    /* ---------------- 文件 ---------------- */

    fun listFiles(path: String?): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.utf(path ?: "")
        send(Proto.T_FILE_LIST_REQ, w.toByteArray())
        return true
    }

    fun pullFile(path: String?): Boolean {
        if (!ready) return false
        val w = Link.W()
        w.utf(path ?: "")
        send(Proto.T_FILE_PULL_REQ, w.toByteArray())
        return true
    }

    /* ---------------- 输入 ---------------- */

    /** 触摸快照。 */
    fun touch(ids: IntArray, xs: FloatArray, ys: FloatArray) {
        if (ready) {
            val w = Link.W()
            w.i(ids.size)
            for (i in ids.indices) {
                w.i(ids[i]).f(xs[i]).f(ys[i])
            }
            send(Proto.T_TOUCH, w.toByteArray())
            return
        }
        val svc = VantaAccessibilityService.live
        if (svc != null) {
            acc = true
            svc.touch(ids, xs, ys)
            return
        }
        if (fallback) touchFallback(ids, xs, ys)
    }

    private fun touchFallback(ids: IntArray, xs: FloatArray, ys: FloatArray) {
        if (ids.size == 0) {
            if (down) {
                down = false
                val x0 = startX
                val y0 = startY
                val x1 = lastX
                val y1 = lastY
                val moved = Math.abs(x1 - x0) > 10 || Math.abs(y1 - y0) > 10
                val dur = Math.max(40L, Math.min(1200L, System.currentTimeMillis() - downAt))
                bg.execute(Runnable {
                    try {
                        val cmd = if (moved)
                            "input swipe " + x0.toInt() + " " + y0.toInt() + " " + x1.toInt() + " " +
                                    y1.toInt() + " " + dur
                        else
                            "input tap " + x0.toInt() + " " + y0.toInt()
                        RootShell.get().run(cmd, 5000)
                    } catch (_: Throwable) {
                    }
                })
            }
            return
        }
        if (!down) {
            down = true
            downAt = System.currentTimeMillis()
            startX = xs[0]
            startY = ys[0]
        }
        lastX = xs[0]
        lastY = ys[0]
    }

    fun key(keyCode: Int, action: Int) {
        if (ready) {
            val w = Link.W()
            w.i(keyCode).i(action)
            send(Proto.T_KEY, w.toByteArray())
            return
        }
        val svc = VantaAccessibilityService.live
        if (svc != null) {
            acc = true
            svc.key(keyCode, action)
            return
        }
        if (fallback && action == 0) {
            bg.execute(Runnable {
                try {
                    RootShell.get().run("input keyevent " + keyCode, 5000)
                } catch (_: Throwable) {
                }
            })
        }
    }

    fun tapKey(keyCode: Int) {
        key(keyCode, 0)
        key(keyCode, 1)
    }

    /** 纯 ASCII 走 input text；返回 false 表示需要走剪贴板粘贴。 */
    fun text(s: String?): Boolean {
        if (s == null || s.length == 0) return true
        for (i in 0 until s.length) {
            if (s[i].code > 127) return false
        }
        if (ready) {
            val w = Link.W()
            w.utf(s)
            send(Proto.T_TEXT, w.toByteArray())
            return true
        }
        val svc = VantaAccessibilityService.live
        if (svc != null) return svc.text(s)
        return false
    }

    fun paste() {
        tapKey(KEYCODE_PASTE)
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            link?.close()
        } catch (_: Throwable) {
        }
        try {
            proc?.destroy()
        } catch (_: Throwable) {
        }
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        bg.shutdownNow()
        killStaleAgents()
    }

    /**
     * 清理上一次会话残留的根代理进程。
     *
     * <p>不清理的话，旧的 app_process 会继续持有虚拟屏镜像：新会话虽然连上了，
     * 但采集到的是旧镜像，控制端画面就"卡住不动"。这也是长时间反复连接后
     * 出现一堆 app_process 的原因。
     */
    private fun killStaleAgents() {
        val cmd = "ps -A -o PID,ARGS 2>/dev/null" +
                " | grep 'vanta[.]remote[.]root[.]RootAgent' | grep -v grep" +
                " | awk '{print \$1}' | xargs -r kill -9"
        try {
            val p = RootShell.get().exec(cmd)
            drainErr(p)
            p.waitFor()
            Thread.sleep(400)
        } catch (_: Throwable) {
        }
    }

    private companion object {
        private const val KEYCODE_PASTE = 279
    }
}
