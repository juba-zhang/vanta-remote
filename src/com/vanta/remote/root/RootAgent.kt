package com.vanta.remote.root

import com.vanta.remote.net.Link
import com.vanta.remote.net.Proto
import java.net.InetAddress
import java.net.Socket

/**
 * VANTA 根代理：以 root 身份跑在 app_process 里，替 App 干所有需要系统权限的活。
 *
 * 职责：
 *  1. 输入注入（精确到帧的多点触摸 / 按键 / ASCII 文本）；
 *  2. 屏幕采集（SurfaceControl 虚拟屏 + MediaCodec，H.264 或 H.265）；
 *  3. 音频采集（AudioRecord REMOTE_SUBMIX + AAC-LC）；
 *  4. 文件浏览与读取（读 /sdcard，供控制端反向拉文件）。
 *
 * 启动方式（由 App 侧 Injector 用 su 拉起）：
 *   CLASSPATH=&lt;apk&gt; app_process /system/bin com.vanta.remote.root.RootAgent &lt;port&gt;
 * 随后本进程主动回连 127.0.0.1:&lt;port&gt;，双方用同一套 [type][len][payload] 帧通信。
 *
 * 为什么要单独一个进程：注入需要 INJECT_EVENTS、虚拟屏需要 SurfaceControl 隐藏接口、
 * 音频需要 CAPTURE_AUDIO_OUTPUT、文件需要读别人目录 —— 这些 App 自身都拿不到，root uid 才有。
 */
class RootAgent {

    /** InputInject 构造会抛受检异常，放到 run() 里再建 */
    private lateinit var inject: InputInject
    private val stateLock = Any()

    private lateinit var link: Link
    private var screen: ScreenEncoder? = null
    private var audio: AudioEncoder? = null
    private var jpeg: JpegCapturer? = null

    @Volatile
    private var running = true

    private fun run(port: Int) {
        inject = InputInject()
        val s = Socket(InetAddress.getByName("127.0.0.1"), port)
        s.tcpNoDelay = true
        val l = Link(s)
        link = l
        l.send(Proto.T_PONG, ByteArray(0)) // 就绪握手
        try {
            loop(l)
        } finally {
            running = false
            stopMedia()
            try {
                l.close()
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun loop(l: Link) {
        while (running) {
            val f = l.read()
            when (f.type) {
                Proto.T_TOUCH -> {
                    val r = Link.R(f.data)
                    val n = r.i()
                    if (n < 0 || n > 10) {
                        // 非法帧，忽略
                    } else {
                        val ids = IntArray(n)
                        val xs = FloatArray(n)
                        val ys = FloatArray(n)
                        for (i in 0 until n) {
                            ids[i] = r.i()
                            xs[i] = r.f()
                            ys[i] = r.f()
                        }
                        inject.touch(ids, xs, ys)
                    }
                }
                Proto.T_KEY -> {
                    val r = Link.R(f.data)
                    inject.key(r.i(), r.i())
                }
                Proto.T_TEXT -> {
                    val r = Link.R(f.data)
                    val text = r.utf()
                    if (!inject.text(text)) System.err.println("text not ascii: " + text)
                }
                Proto.T_VIDEO_START -> {
                    val r = Link.R(f.data)
                    val codec = r.i()
                    val w = r.i()
                    val h = r.i()
                    val bitrate = r.i()
                    startScreen(codec, w, h, bitrate)
                }
                Proto.T_VIDEO_STOP -> {
                    stopScreen()
                }
                Proto.T_QUALITY -> {
                    val r = Link.R(f.data)
                    val br = r.i()
                    val div = r.i()
                    val se = screen
                    if (se != null) se.setParams(br, div)
                }
                Proto.T_REQ_KEY -> {
                    val se = screen
                    if (se != null) se.requestKeyFrame()
                }
                Proto.T_AUDIO_START -> {
                    val r = Link.R(f.data)
                    val sr = r.i()
                    val ch = r.i()
                    startAudio(sr, ch)
                }
                Proto.T_AUDIO_STOP -> {
                    stopAudio()
                }
                Proto.T_JPEG_START -> {
                    val r = Link.R(f.data)
                    val w = r.i()
                    val h = r.i()
                    val q = r.i()
                    val fps = r.i()
                    startJpeg(w, h, q, fps)
                }
                Proto.T_JPEG_STOP -> {
                    stopJpeg()
                }
                Proto.T_FILE_LIST_REQ -> {
                    val path = Link.R(f.data).utf()
                    replyList(path)
                }
                Proto.T_FILE_PULL_REQ -> {
                    val path = Link.R(f.data).utf()
                    pullFile(path)
                }
                Proto.T_PING -> {
                    l.send(Proto.T_PONG, ByteArray(0))
                }
                Proto.T_BYE -> {
                    running = false
                    if (::inject.isInitialized) inject.releaseAll()
                }
                else -> {
                }
            }
        }
    }

    /* ---------------- 屏幕采集 ---------------- */

    private fun startScreen(codec: Int, w: Int, h: Int, bitrate: Int) {
        synchronized(stateLock) {
            val cur = screen
            if (cur != null && cur.isRunning()) {
                cur.setParams(bitrate, 1)
                return
            }
            val se = ScreenEncoder(object : ScreenEncoder.Sink {
                override fun onConfig(codec: Int, csd0: ByteArray?, csd1: ByteArray?, width: Int, height: Int) {
                    sendVideoConfig(codec, csd0, csd1, width, height)
                }

                override fun onFrame(annexb: ByteArray, ptsUs: Long, keyframe: Boolean) {
                    sendVideoFrame(annexb, ptsUs, keyframe)
                }

                override fun onLog(msg: String) {
                    log(msg)
                }
            })
            se.setDisplaySize(w, h)
            se.start(codec, bitrate, 1)
            screen = se
        }
    }

    private fun stopScreen() {
        synchronized(stateLock) {
            val cur = screen
            if (cur != null) {
                cur.stop()
                screen = null
            }
        }
    }

    /* ---------------- 音频采集 ---------------- */

    private fun startAudio(sampleRate: Int, channels: Int) {
        synchronized(stateLock) {
            val cur = audio
            if (cur != null && cur.isRunning()) return
            val ae = AudioEncoder(object : AudioEncoder.Sink {
                override fun onConfig(sr: Int, ch: Int, asc: ByteArray?) {
                    sendAudioConfig(sr, ch, asc)
                }

                override fun onFrame(frame: ByteArray, ptsUs: Long) {
                    sendAudioFrame(frame, ptsUs)
                }

                override fun onLog(msg: String) {
                    log(msg)
                }
            })
            ae.start(sampleRate, channels)
            audio = ae
        }
    }

    private fun stopAudio() {
        synchronized(stateLock) {
            val cur = audio
            if (cur != null) {
                cur.stop()
                audio = null
            }
        }
    }

    private fun stopMedia() {
        stopScreen()
        stopAudio()
        stopJpeg()
    }

    /* ---------------- JPEG 抓屏（给 PC 类对端） ---------------- */

    private fun startJpeg(w: Int, h: Int, quality: Int, fps: Int) {
        synchronized(stateLock) {
            val cur = jpeg
            if (cur != null && cur.isRunning()) return
            val jc = JpegCapturer(object : JpegCapturer.Sink {
                override fun onFrame(data: ByteArray, width: Int, height: Int, ptsUs: Long) {
                    try {
                        val p = Link.W()
                        p.i(width).i(height).l(ptsUs).bytes(data)
                        link.send(Proto.T_JPEG_FRAME, p.toByteArray())
                    } catch (ignored: Throwable) {
                    }
                }

                override fun onLog(msg: String) {
                    log(msg)
                }
            })
            jc.setQuality(quality)
            jc.setMaxFps(fps)
            if (jc.start(w, h)) jpeg = jc
        }
    }

    private fun stopJpeg() {
        synchronized(stateLock) {
            val cur = jpeg
            if (cur != null) {
                cur.stop()
                jpeg = null
            }
        }
    }

    /* ---------------- 文件 ---------------- */

    private fun replyList(path: String?) {
        try {
            val list = FileOps.list(path)
            val w = Link.W()
            w.utf(if (path == null) "" else path).i(list.size)
            for (e in list) {
                w.utf(e.name).l(e.size).i(if (e.dir) 1 else 0)
            }
            link.send(Proto.T_FILE_LIST_RESP, w.toByteArray())
        } catch (t: Throwable) {
            log("列目录失败: " + t)
        }
    }

    private fun pullFile(path: String?) {
        val t = Thread(Runnable {
            FileOps.read(path, object : FileOps.ChunkSink {
                override fun onBegin(name: String, size: Long) {
                    val w = Link.W()
                    w.utf(name).l(size)
                    link.send(Proto.T_FILE_PULL_BEGIN, w.toByteArray())
                }

                override fun onChunk(data: ByteArray, len: Int) {
                    val w = Link.W()
                    w.raw(data, 0, len)
                    link.send(Proto.T_FILE_PULL_CHUNK, w.toByteArray())
                }

                override fun onEnd() {
                    link.send(Proto.T_FILE_PULL_END, ByteArray(0))
                }

                override fun onError(msg: String) {
                    try {
                        val w = Link.W()
                        w.utf(msg)
                        link.send(Proto.T_FILE_PULL_ERR, w.toByteArray())
                    } catch (ignored: Throwable) {
                    }
                }
            })
        }, "vanta-pull")
        t.isDaemon = true
        t.start()
    }

    /* ---------------- 发送 ---------------- */

    private fun sendVideoConfig(codec: Int, csd0: ByteArray?, csd1: ByteArray?, w: Int, h: Int) {
        try {
            val w2 = Link.W()
            w2.i(codec).i(w).i(h).i(rotation()).bytes(csd0 ?: ByteArray(0)).bytes(csd1 ?: ByteArray(0))
            link.send(Proto.T_VIDEO_CONFIG, w2.toByteArray())
        } catch (t: Throwable) {
            log("发送视频配置失败: " + t)
        }
    }

    private fun sendVideoFrame(annexb: ByteArray, ptsUs: Long, keyframe: Boolean) {
        try {
            val w = Link.W()
            w.l(ptsUs).i(if (keyframe) 1 else 0).bytes(annexb)
            link.send(Proto.T_VIDEO_DATA, w.toByteArray())
        } catch (t: Throwable) {
            log("发送视频帧失败: " + t)
        }
    }

    private fun sendAudioConfig(sampleRate: Int, channels: Int, asc: ByteArray?) {
        try {
            val w = Link.W()
            w.i(sampleRate).i(channels).bytes(asc ?: ByteArray(0))
            link.send(Proto.T_AUDIO_CONFIG, w.toByteArray())
        } catch (t: Throwable) {
            log("发送音频配置失败: " + t)
        }
    }

    private fun sendAudioFrame(frame: ByteArray, ptsUs: Long) {
        try {
            val w = Link.W()
            w.l(ptsUs).bytes(frame)
            link.send(Proto.T_AUDIO_DATA, w.toByteArray())
        } catch (t: Throwable) {
            log("发送音频帧失败: " + t)
        }
    }

    private fun log(msg: String) {
        android.util.Log.i("VantaAgent", msg)
        try {
            val w = Link.W()
            w.utf(msg)
            link.send(Proto.T_LOG, w.toByteArray())
        } catch (ignored: Throwable) {
        }
    }

    /** 当前屏幕旋转角（送给控制端做画面方向提示）。 */
    private fun rotation(): Int {
        try {
            val ctx = ActivityThreadHolder.context()
            if (ctx == null) return 0
            val dm = ctx.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            when (d.rotation) {
                android.view.Surface.ROTATION_90 -> return 90
                android.view.Surface.ROTATION_180 -> return 180
                android.view.Surface.ROTATION_270 -> return 270
                else -> return 0
            }
        } catch (t: Throwable) {
            return 0
        }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            var port = 0
            try {
                port = Integer.parseInt(args[0])
            } catch (ignored: Throwable) {
            }
            if (port <= 0) {
                System.err.println("usage: RootAgent <port>")
                return
            }
            // 主线程要有 Looper：DisplayManager / 虚拟屏内部会往主线程投递消息
            ActivityThreadHolder.prepareMainThread()
            ActivityThreadHolder.warmUp()
            val p = port
            val worker = Thread(Runnable {
                try {
                    RootAgent().run(p)
                } catch (t: Throwable) {
                    t.printStackTrace()
                } finally {
                    try {
                        android.os.Looper.getMainLooper().quit()
                    } catch (ignored: Throwable) {
                    }
                    // 兜底：即使 stopMedia() 卡在 MediaCodec 释放里，也必须让进程真的退出，
                    // 否则残留的根代理会一直占着虚拟屏，下一次会话画面就卡住不动。
                    val kill = Thread(Runnable {
                        try {
                            Thread.sleep(1500L)
                        } catch (ignored: Throwable) {
                        }
                        Runtime.getRuntime().halt(0)
                    }, "vanta-agent-exit")
                    kill.isDaemon = true
                    kill.start()
                }
            }, "vanta-agent")
            worker.isDaemon = true
            worker.start()
            try {
                android.os.Looper.loop()
            } catch (ignored: Throwable) {
            }
        }
    }
}
