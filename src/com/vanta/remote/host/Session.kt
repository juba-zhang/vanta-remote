package com.vanta.remote.host

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import com.vanta.remote.net.Link
import com.vanta.remote.net.Proto
import com.vanta.remote.util.Util
import java.io.FileOutputStream
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 一次远程控制会话：鉴权 + 抓屏下发 + 输入注入。 */
class Session(
    ctx: Context,
    private val socket: Socket,
    private val pinGate: PinGate,
    clientIp: String?
) : Injector.Listener {

    private val ctx: Context = ctx.applicationContext
    private val clientIpField: String? = clientIp

    private var link: Link? = null
    private var injector: Injector? = null
    private var capturer: Capturer? = null
    private var projectionCapturer: ProjectionCapturer? = null
    private var receiver: FileReceiver? = null

    /** 语音对讲：控制端上行 PCM16 16k mono，这里排队播放 */
    private val micQueue = ArrayBlockingQueue<ByteArray>(64)
    private var micPlayer: android.media.AudioTrack? = null
    private var micThread: Thread? = null
    private var playbackAudio: PlaybackAudio? = null

    /** 画面是否走根代理的虚拟屏（否则是 screenrecord 兜底） */
    @Volatile
    private var agentVideo: Boolean = false

    /** 当前编码格式（Proto.CODEC_AVC / CODEC_HEVC） */
    @Volatile
    private var videoCodec: Int = Proto.CODEC_AVC

    /** 控制端是否要音频 */
    @Volatile
    private var audioOn: Boolean = false

    /** 画面是否走 JPEG 帧（PC 类对端没有硬件解码时） */
    @Volatile
    private var jpegVideo: Boolean = false

    /** 正在下载的被控端文件 */
    @Volatile
    private var pullOut: FileOutputStream? = null

    /** 文件写入串行化（有界队列 + CallerRuns 形成背压），避免拖慢输入处理 */
    private val fileExec = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(64),
        ThreadPoolExecutor.CallerRunsPolicy()
    )

    @Volatile
    private var alive: Boolean = true

    @Volatile
    private var lastRecvAt: Long = System.currentTimeMillis()

    private var ptsUs: Long = 0
    private var bytesSinceStats: Long = 0
    private var framesSinceStats: Int = 0
    private var statsAt: Long = System.currentTimeMillis()

    fun isAlive(): Boolean {
        return alive
    }

    fun clientIp(): String? {
        return clientIpField
    }

    /** 握手：校验版本与 PIN。失败时已把原因回给对方。 */
    fun handshake(): Boolean {
        try {
            val l = Link(socket)
            link = l
            l.setTimeout(10000)
            val f = l.read()
            if (f.type != Proto.T_HELLO) {
                reply(Proto.ST_ERROR, "握手包类型错误")
                return false
            }
            val r = Link.R(f.data)
            val ver = r.i()
            val name = r.utf()
            val givenPin = r.utf()
            if (ver != Proto.VERSION) {
                reply(Proto.ST_VERSION, "协议版本 " + ver + " != " + Proto.VERSION)
                return false
            }
            if (pinGate.expired()) {
                reply(Proto.ST_PIN_EXPIRED, "PIN 已过期，请在被控端重新生成")
                HostCore.log("拒绝来自 " + clientIpField + " 的连接：PIN 已过期")
                return false
            }
            val expectPin = pinGate.currentPin()
            if (expectPin.isNotEmpty() && expectPin != givenPin) {
                reply(Proto.ST_BAD_PIN, "PIN 校验失败")
                HostCore.log("拒绝来自 " + clientIpField + " 的连接：PIN 错误")
                return false
            }
            val size = screenSize()
            val w = Link.W()
            w.i(Proto.ST_OK).utf(Util.deviceName()).i(Util.apiLevel())
                .i(size.x).i(size.y).i(rotation()).utf("ok")
            l.send(Proto.T_HELLO_RESP, w.toByteArray())
            l.setTimeout(0)
            HostCore.clientConnected = true
            android.util.Log.i("FYHost", "handshake ok from " + clientIpField)
            HostCore.clientInfo = name + " @ " + clientIpField
            HostCore.log("已连接: " + HostCore.clientInfo + (if (expectPin.isEmpty()) "（无 PIN）" else ""))
            return true
        } catch (t: Throwable) {
            HostCore.log("握手异常: " + t)
            return false
        }
    }

    private fun reply(status: Int, msg: String) {
        try {
            val w = Link.W()
            w.i(status).utf("").i(Util.apiLevel()).i(0).i(0).i(0).utf(msg)
            // 与 Java 一致：link 为 null 时这里会 NPE，再被下面的 catch 吞掉
            link!!.send(Proto.T_HELLO_RESP, w.toByteArray())
        } catch (_: Throwable) {
        }
    }

    private fun screenSize(): Point {
        val p = Point(0, 0)
        try {
            val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplay(Display.DEFAULT_DISPLAY)
            d.getRealSize(p)
        } catch (_: Throwable) {
        }
        return p
    }

    private fun rotation(): Int {
        try {
            val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
                .getDisplay(Display.DEFAULT_DISPLAY)
            return when (d.getRotation()) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        } catch (_: Throwable) {
            return 0
        }
    }

    /** 握手成功后启动注入通道、画面与输入线程。 */
    fun start() {
        val inj = Injector(object : Injector.Log {
            override fun log(s: String) {
                HostCore.log(s)
            }
        })
        injector = inj
        inj.setListener(this)
        if (!inj.start(ctx)) {
            val im = inj.modeLabel()
            if (im.indexOf("无障碍") >= 0) {
                HostCore.log("注意：没有 root，输入改走无障碍（免 root / 免 ADB）；画面用投屏授权，未授权时退化为 screenrecord")
            } else {
                HostCore.log("注意：注入通道未就绪（既没有 root，也没开无障碍服务），画面退化为 screenrecord（H.265/音频不可用）")
            }
        }
        HostCore.injectMode = inj.modeLabel()

        receiver = FileReceiver(ctx, object : FileReceiver.Log {
            override fun log(msg: String) {
                HostCore.log(msg)
                sendLog(msg)
            }
        })

        val screen = screenSize()
        if (HostCore.jpegOnly) {
            startJpegVideo(screen)
        } else if (inj.isReady() && inj.startVideo(HostCore.codec, screen.x, screen.y, HostCore.bitrate)) {
            agentVideo = true
            videoCodec = HostCore.codec
            HostCore.captureMode = "root 虚拟屏"
            HostCore.log("画面采集：根代理虚拟屏 " + Proto.codecName(HostCore.codec))
        } else if (HostCore.projection != null) {
            startProjectionCapture(screen)
        } else {
            startScreenrecordCapture(screen)
        }

        val t = Thread(object : Runnable {
            override fun run() {
                inputLoop()
            }
        }, "fy-input")
        t.isDaemon = true
        t.start()

        val s = Thread(object : Runnable {
            override fun run() {
                statsLoop()
            }
        }, "fy-stats")
        s.isDaemon = true
        s.start()
    }

    /** 切到 JPEG 帧模式：给 PC 客户端这类没有硬件解码能力的对端。 */
    private fun startJpegVideo(screen: Point) {
        if (injector == null || !injector!!.isReady()) {
            sendLog("根代理不可用，无法提供 JPEG 画面")
            return
        }
        if (projectionCapturer != null) {
            projectionCapturer!!.stop()
            projectionCapturer = null
        }
        if (capturer != null) {
            capturer!!.stop()
            capturer = null
        }
        injector!!.stopVideo()
        agentVideo = false
        jpegVideo = true
        injector!!.startJpeg(screen.x, screen.y, HostCore.jpegQuality, HostCore.jpegFps)
        HostCore.log("画面采集：JPEG 帧模式 " + screen.x + "x" + screen.y
                + "，质量 " + HostCore.jpegQuality + "，上限 " + HostCore.jpegFps + "fps")
    }

    /** 切回编码流模式。 */
    private fun startCodecVideo() {
        if (injector == null || !injector!!.isReady()) return
        injector!!.stopJpeg()
        jpegVideo = false
        val screen = screenSize()
        if (injector!!.startVideo(HostCore.codec, screen.x, screen.y, HostCore.bitrate)) {
            agentVideo = true
            videoCodec = HostCore.codec
            HostCore.log("画面采集：切回 " + Proto.codecName(HostCore.codec))
        } else if (HostCore.projection != null) {
            startProjectionCapture(screen)
        } else {
            startScreenrecordCapture(screen)
        }
    }

    /**
     * 免 root 采集：MediaProjection 镜像 + 硬件编码，H.264/H.265 都行。
     * 授权来自被控端界面的「允许投屏」（HostCore.projection）。
     */
    private fun startProjectionCapture(screen: Point) {
        val proj = HostCore.projection
        if (proj == null) {
            startScreenrecordCapture(screen)
            return
        }
        agentVideo = false
        val c = ProjectionCapturer(ctx, object : ProjectionCapturer.Sink {
            override fun onConfig(codec: Int, csd0: ByteArray, csd1: ByteArray, width: Int, height: Int) {
                videoCodec = codec
                sendConfig(codec, csd0, csd1, width, height)
            }

            override fun onFrame(avcc: ByteArray, ptsUs: Long, keyframe: Boolean) {
                sendVideo(avcc, keyframe)
            }

            override fun onLog(msg: String) {
                HostCore.log(msg)
                sendLog(msg)
            }
        }, HostCore.bitrate, HostCore.codec)
        if (c.start(proj)) {
            projectionCapturer = c
            videoCodec = HostCore.codec
            HostCore.captureMode = "投屏授权（免 root）"
            HostCore.log("画面采集：投屏授权 " + Proto.codecName(HostCore.codec) + "（免 root）")
        } else {
            HostCore.log("免 root 采集启动失败，回退 screenrecord")
            startScreenrecordCapture(screen)
        }
    }

    /** 兜底采集：root shell 里跑 screenrecord（只有 H.264，单次 180 秒）。 */
    private fun startScreenrecordCapture(screen: Point) {
        agentVideo = false
        videoCodec = Proto.CODEC_AVC
        HostCore.captureMode = "screenrecord 兜底"
        val c = Capturer(object : Capturer.Exec {
            override fun run(shellCmd: String): Process {
                return RootShell.get().exec(shellCmd)
            }
        }, HostCore.bitrate, object : Capturer.Sink {
            override fun onConfig(sps: ByteArray, pps: ByteArray, width: Int, height: Int) {
                sendConfig(Proto.CODEC_AVC, sps, pps, width, height)
            }

            override fun onAccessUnit(avcc: ByteArray, keyframe: Boolean) {
                sendVideo(avcc, keyframe)
            }

            override fun onLog(msg: String) {
                HostCore.log(msg)
                sendLog(msg)
            }
        })
        capturer = c
        c.setDisplaySize(screen.x, screen.y)
        c.start()
    }

    private fun sendLog(msg: String) {
        val l = link
        if (l == null || !alive) return
        try {
            val payload = Link.W()
            payload.utf(msg)
            l.send(Proto.T_LOG, payload.toByteArray())
        } catch (_: Throwable) {
        }
    }

    private fun sendConfig(codec: Int, csd0: ByteArray, csd1: ByteArray, w: Int, h: Int) {
        val l = link
        if (l == null || !alive) return
        try {
            val payload = Link.W()
            payload.i(codec).i(w).i(h).i(rotation()).bytes(csd0).bytes(csd1)
            l.send(Proto.T_VIDEO_CONFIG, payload.toByteArray())
            HostCore.log("视频流已就绪: " + Proto.codecName(codec) + " " + w + "x" + h
                    + " 旋转" + rotation() + "°")
        } catch (e: Throwable) {
            close("发送视频配置失败: " + e.message)
        }
    }

    private fun sendVideo(avcc: ByteArray, keyframe: Boolean) {
        val l = link
        if (l == null || !alive) return
        try {
            val payload = Link.W()
            payload.l(ptsUs).i(if (keyframe) 1 else 0).bytes(avcc)
            ptsUs += 16666L
            l.send(Proto.T_VIDEO_DATA, payload.toByteArray())
            bytesSinceStats += avcc.size + 24
            framesSinceStats++
        } catch (e: Throwable) {
            close("发送视频数据失败: " + e.message)
        }
    }

    private fun statsLoop() {
        try {
            while (alive) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    break
                }
                val now = System.currentTimeMillis()
                val dt = Math.max(1L, now - statsAt)
                val fps = (framesSinceStats * 1000L / dt).toInt()
                val kbps = (bytesSinceStats * 8L / dt).toInt()
                framesSinceStats = 0
                bytesSinceStats = 0
                statsAt = now
                HostCore.statFps = fps
                HostCore.statKbps = kbps
                val l = link
                if (l == null) break
                try {
                    val payload = Link.W()
                    payload.i(fps).i(kbps)
                    l.send(Proto.T_STATS, payload.toByteArray())
                } catch (e: Throwable) {
                    close("连接已断开")
                    return
                }
                if (now - lastRecvAt > 30000) {
                    close("控制端 30 秒无响应")
                    return
                }
                HostCore.notifyChanged()
            }
        } catch (t: Throwable) {
            HostCore.log("统计线程结束: " + t)
        }
    }

    private fun inputLoop() {
        try {
            while (alive) {
                // 与 Java 一致：此处 link 必非空，为 null 时同样 NPE 并被下面的 catch 接住
                val f = link!!.read()
                lastRecvAt = System.currentTimeMillis()
                when (f.type) {
                    Proto.T_TOUCH -> {
                        val r = Link.R(f.data)
                        val n = r.i()
                        // 原 Java 里 n 越界时 break 只跳出 switch，本帧其余内容跳过
                        if (n in 0..10) {
                            val ids = IntArray(n)
                            val xs = FloatArray(n)
                            val ys = FloatArray(n)
                            for (i in 0 until n) {
                                ids[i] = r.i()
                                xs[i] = r.f()
                                ys[i] = r.f()
                            }
                            if (injector != null) injector!!.touch(ids, xs, ys)
                        }
                    }
                    Proto.T_KEY -> {
                        val r = Link.R(f.data)
                        if (injector != null) injector!!.key(r.i(), r.i())
                    }
                    Proto.T_TEXT -> {
                        val text = Link.R(f.data).utf()
                        val done = injector != null && injector!!.isReady() && injector!!.text(text)
                        if (!done) pasteViaClipboard(text)
                    }
                    Proto.T_CLIP_SET -> {
                        // 只写剪贴板，不粘贴
                        val text = Link.R(f.data).utf()
                        try {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("vanta", text))
                            sendLog("已写入被控端剪贴板 (" + text.length + " 字)")
                        } catch (e: Throwable) {
                            sendLog("写入剪贴板失败: " + e)
                        }
                    }
                    Proto.T_QUALITY -> {
                        val qr = Link.R(f.data)
                        val br = qr.i()
                        val div = qr.i()
                        if (agentVideo) {
                            if (injector != null) injector!!.setQuality(br, div)
                        } else if (projectionCapturer != null) {
                            projectionCapturer!!.setQuality(br, div)
                        } else if (capturer != null) {
                            capturer!!.setParams(br, div)
                        }
                    }
                    Proto.T_VIDEO_FMT -> {
                        val mode = Link.R(f.data).i()
                        if (mode >= 1 && !jpegVideo) {
                            startJpegVideo(screenSize())
                            sendLog("对端请求 JPEG 画面，已切换")
                        } else if (mode == 0 && jpegVideo) {
                            startCodecVideo()
                            sendLog("对端请求编码流，已切回")
                        }
                    }
                    Proto.T_AUDIO_ON -> {
                        audioOn = Link.R(f.data).i() != 0
                        if (!audioOn) {
                            if (injector != null) injector!!.stopAudio()
                            stopPlaybackAudio()
                        } else if (!HostCore.audioEnabled) {
                            sendLog("被控端关闭了音频转发（可在被控端界面打开）")
                            audioOn = false
                        } else if (injector != null) {
                            if (!injector!!.startAudio(AUDIO_RATE, AUDIO_CHANNELS)) {
                                sendLog("根代理音频启动失败")
                                audioOn = false
                            }
                        } else if (!startPlaybackAudio()) {
                            audioOn = false
                        }
                    }
                    Proto.T_CODEC_REQ -> {
                        val c = Link.R(f.data).i()
                        HostCore.codec = c
                        if (agentVideo && injector != null) {
                            val sc = screenSize()
                            injector!!.stopVideo()
                            injector!!.startVideo(c, sc.x, sc.y, HostCore.bitrate)
                            videoCodec = c
                            sendLog("已切换编码为 " + Proto.codecName(c))
                        } else {
                            sendLog("当前是 screenrecord 兜底采集，只支持 H.264")
                        }
                    }
                    Proto.T_FILE_LIST_REQ -> {
                        val path = Link.R(f.data).utf()
                        if (injector == null || !injector!!.listFiles(path)) {
                            sendLog("根代理不可用，无法浏览被控端文件")
                            val l = link
                            if (l != null) {
                                val w2 = Link.W()
                                w2.utf(path).i(0)
                                l.send(Proto.T_FILE_LIST_RESP, w2.toByteArray())
                            }
                        }
                    }
                    Proto.T_FILE_PULL_REQ -> {
                        val path = Link.R(f.data).utf()
                        if (injector == null || !injector!!.pullFile(path)) {
                            val l = link
                            if (l != null) {
                                val w2 = Link.W()
                                w2.utf("根代理不可用，无法拉取被控端文件")
                                l.send(Proto.T_FILE_PULL_ERR, w2.toByteArray())
                            }
                        }
                    }
                    Proto.T_FILE_BEGIN -> {
                        val fr = Link.R(f.data)
                        val fileName = fr.utf()
                        val total = fr.l()
                        val rx = receiver
                        val l = link
                        if (rx != null) {
                            fileExec.execute(object : Runnable {
                                override fun run() {
                                    val existing = rx.begin(fileName, total)
                                    if (existing >= 0 && l != null) {
                                        try {
                                            val w = Link.W()
                                            w.utf(fileName).l(total).l(existing)
                                            l.send(Proto.T_FILE_RESUME, w.toByteArray())
                                        } catch (_: Throwable) {
                                        }
                                    }
                                }
                            })
                        }
                    }
                    Proto.T_FILE_CHUNK -> {
                        val chunk = Link.R(f.data).bytes()
                        val rx2 = receiver
                        if (rx2 != null && chunk.size > 0) {
                            val copy = chunk
                            fileExec.execute(object : Runnable {
                                override fun run() {
                                    rx2.chunk(copy)
                                }
                            })
                        }
                    }
                    Proto.T_FILE_END -> {
                        val rx3 = receiver
                        if (rx3 != null) {
                            fileExec.execute(object : Runnable {
                                override fun run() {
                                    rx3.end()
                                }
                            })
                        }
                    }
                    Proto.T_CLIP_GET -> {
                        sendClipboard()
                    }

                    Proto.T_MIC_ON -> {
                        val on = f.data.isNotEmpty() && f.data[0].toInt() != 0
                        setMicPlayback(on)
                    }

                    Proto.T_MIC_DATA -> {
                        try {
                            val r = Link.R(f.data)
                            r.l()
                            val pcm = r.bytes()
                            if (pcm.isNotEmpty() && micPlayer != null) micQueue.offer(pcm)
                        } catch (t: Throwable) {
                            HostCore.log("语音帧解析失败: " + t)
                        }
                    }
                    Proto.T_REQ_KEY -> {
                        if (agentVideo) {
                            if (injector != null) injector!!.requestKeyframe()
                        } else if (projectionCapturer != null) {
                            projectionCapturer!!.requestKeyframe()
                        } else if (capturer != null) {
                            capturer!!.requestKeyframe()
                        }
                    }
                    Proto.T_PRIVACY -> {
                        val on = f.data.isNotEmpty() && f.data[0].toInt() != 0
                        PrivacyCurtain.set(ctx, on)
                        val black = PrivacyCurtain.isApplied()
                        sendLog(if (black) "隐私黑屏已开启（本机屏幕亮度已调至 0）"
                                else if (on) "隐私黑屏开启失败（root 不可用？）"
                                else "隐私黑屏已关闭，屏幕亮度已恢复")
                    }
                    Proto.T_PING -> {
                        link!!.send(Proto.T_PONG, ByteArray(0))
                    }
                    Proto.T_BYE -> {
                        HostCore.log("控制端主动断开")
                        alive = false
                    }
                    else -> {
                    }
                }
            }
        } catch (t: Throwable) {
            if (alive) HostCore.log("输入通道结束: " + t.message)
        } finally {
            close("会话结束")
        }
    }

    private fun pasteViaClipboard(text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("vanta", text))
            if (injector != null) injector!!.paste()
        } catch (t: Throwable) {
            HostCore.log("粘贴失败: " + t)
        }
    }

    private fun setMicPlayback(on: Boolean) {
        if (on) {
            if (micPlayer != null) return
            try {
                val min = android.media.AudioTrack.getMinBufferSize(
                    16000, android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT)
                val track = android.media.AudioTrack(
                    android.media.AudioManager.STREAM_MUSIC, 16000,
                    android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT,
                    if (min > 6400) min else 6400,
                    android.media.AudioTrack.MODE_STREAM)
                if (track.state != android.media.AudioTrack.STATE_INITIALIZED) {
                    track.release()
                    HostCore.log("语音播放初始化失败")
                    return
                }
                track.play()
                micPlayer = track
                micQueue.clear()
                val t = Thread(object : Runnable {
                    override fun run() {
                        while (micPlayer === track) {
                            val b = try {
                                micQueue.poll(500, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                return
                            }
                            if (b == null) continue
                            try {
                                track.write(b, 0, b.size)
                            } catch (_: Throwable) {
                                return
                            }
                        }
                    }
                }, "vanta-mic-play")
                t.isDaemon = true
                micThread = t
                t.start()
            } catch (t: Throwable) {
                HostCore.log("语音播放失败: " + t)
            }
        } else {
            val t = micPlayer
            micPlayer = null
            micQueue.clear()
            if (t != null) {
                try {
                    t.stop()
                } catch (_: Throwable) {
                }
                try {
                    t.release()
                } catch (_: Throwable) {
                }
            }
            micThread = null
        }
    }

    private fun sendClipboard() {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            var text = ""
            if (cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip()!!.getItemCount() > 0) {
                val cs: CharSequence? = cm.getPrimaryClip()!!.getItemAt(0).coerceToText(ctx)
                if (cs != null) text = cs.toString()
            }
            val l = link
            if (l == null) return
            val payload = Link.W()
            payload.utf(text)
            l.send(Proto.T_CLIP_DATA, payload.toByteArray())
        } catch (t: Throwable) {
            HostCore.log("读取剪贴板失败: " + t)
        }
    }

    /* ================= 根代理回传（视频 / 音频 / 文件） ================= */

    override fun onAgentVideoConfig(codec: Int, csd0: ByteArray, csd1: ByteArray, width: Int, height: Int) {
        videoCodec = codec
        sendConfig(codec, csd0, csd1, width, height)
    }

    override fun onAgentVideoFrame(annexb: ByteArray, ptsUs: Long, keyframe: Boolean) {
        sendVideo(annexb, keyframe)
    }

    override fun onAgentJpegFrame(jpeg: ByteArray, width: Int, height: Int, ptsUs: Long) {
        val l = link
        if (l == null || !alive || jpeg.size == 0) return
        try {
            val w = Link.W()
            w.i(width).i(height).l(ptsUs).bytes(jpeg)
            l.send(Proto.T_JPEG_FRAME, w.toByteArray())
            framesSinceStats++
            bytesSinceStats += jpeg.size + 24
        } catch (e: Throwable) {
            close("发送 JPEG 帧失败: " + e.message)
        }
    }

    override fun onAgentAudioConfig(sampleRate: Int, channels: Int, asc: ByteArray) {
        val l = link
        if (l == null || !alive) return
        try {
            val w = Link.W()
            w.i(sampleRate).i(channels).bytes(asc)
            l.send(Proto.T_AUDIO_CONFIG, w.toByteArray())
            HostCore.log("音频流已就绪: " + sampleRate + "Hz " + channels + "ch")
        } catch (e: Throwable) {
            close("发送音频配置失败: " + e.message)
        }
    }

    override fun onAgentAudioFrame(frame: ByteArray, ptsUs: Long) {
        val l = link
        if (l == null || !alive || !audioOn) return
        try {
            val w = Link.W()
            w.l(ptsUs).bytes(frame)
            l.send(Proto.T_AUDIO_DATA, w.toByteArray())
        } catch (_: Throwable) {
        }
    }

    override fun onAgentFileList(path: String, entries: List<Injector.Entry>) {
        val l = link
        if (l == null || !alive) return
        try {
            val w = Link.W()
            w.utf(path).i(entries.size)
            for (e in entries) {
                w.utf(e.name).l(e.size).i(if (e.dir) 1 else 0)
            }
            l.send(Proto.T_FILE_LIST_RESP, w.toByteArray())
        } catch (e: Throwable) {
            HostCore.log("发送目录列表失败: " + e)
        }
    }

    override fun onAgentPullBegin(name: String, size: Long) {
        val l = link
        if (l == null) return
        try {
            val w = Link.W()
            w.utf(name).l(size)
            l.send(Proto.T_FILE_PULL_BEGIN, w.toByteArray())
            HostCore.log("控制端正在拉取: " + name + " (" + (size / 1024) + " KB)")
        } catch (e: Throwable) {
            HostCore.log("开始拉取失败: " + e)
        }
    }

    override fun onAgentPullChunk(data: ByteArray) {
        val l = link
        if (l == null || data.size == 0) return
        try {
            val w = Link.W()
            w.raw(data)
            l.send(Proto.T_FILE_PULL_CHUNK, w.toByteArray())
        } catch (e: Throwable) {
            HostCore.log("转发文件块失败: " + e)
        }
    }

    override fun onAgentPullEnd() {
        val l = link
        if (l == null) return
        try {
            l.send(Proto.T_FILE_PULL_END, ByteArray(0))
            HostCore.log("文件拉取完成")
        } catch (_: Throwable) {
        }
    }

    override fun onAgentPullError(msg: String) {
        val l = link
        if (l == null) return
        try {
            val w = Link.W()
            w.utf(msg)
            l.send(Proto.T_FILE_PULL_ERR, w.toByteArray())
        } catch (_: Throwable) {
        }
        HostCore.log("拉取失败: " + msg)
    }

    override fun onAgentLog(msg: String) {
        HostCore.log(msg)
    }

    fun close(reason: String?) {
        stopPlaybackAudio()
        if (!alive) {
            cleanup()
            return
        }
        alive = false
        if (reason != null) HostCore.log(reason)
        cleanup()
    }

    private fun cleanup() {
        setMicPlayback(false)
        HostCore.clientConnected = false
        HostCore.clientInfo = ""
        HostCore.statFps = 0
        HostCore.statKbps = 0
        // 控制端断开后必须恢复亮度，避免手机一直黑屏
        PrivacyCurtain.restore(ctx)
        if (projectionCapturer != null) {
            projectionCapturer!!.stop()
            projectionCapturer = null
        }
        if (capturer != null) {
            capturer!!.stop()
            capturer = null
        }
        if (jpegVideo && injector != null) {
            injector!!.stopJpeg()
            jpegVideo = false
        }
        try {
            fileExec.shutdown()
            if (!fileExec.awaitTermination(1500, TimeUnit.MILLISECONDS)) {
                fileExec.shutdownNow()
            }
        } catch (_: Throwable) {
        }
        if (receiver != null) {
            receiver!!.end()
            receiver = null
        }
        if (injector != null) {
            injector!!.close()
            injector = null
        }
        if (link != null) {
            link!!.close()
            link = null
        }
        try {
            socket.close()
        } catch (_: Throwable) {
        }
        HostCore.notifyChanged()
    }

    companion object {
        /** 音频采样率（AAC-LC 常用值） */
        private const val AUDIO_RATE = 44100
        private const val AUDIO_CHANNELS = 2
    }
    /* ---------------- 免 root 系统声音（PlaybackCapture） ---------------- */

    private fun startPlaybackAudio(): Boolean {
        val proj = HostCore.projection
        if (proj == null) {
            sendLog("转发声音需要投屏授权：请在被控端点开「允许控制端收听本机声音」")
            return false
        }
        stopPlaybackAudio()
        val a = PlaybackAudio(proj, object : PlaybackAudio.Sink {
            override fun onConfig(sampleRate: Int, channels: Int, asc: ByteArray) {
                onAgentAudioConfig(sampleRate, channels, asc)
            }

            override fun onFrame(frame: ByteArray, ptsUs: Long) {
                onAgentAudioFrame(frame, ptsUs)
            }

            override fun onLog(msg: String) {
                sendLog(msg)
            }
        })
        playbackAudio = a
        a.start()
        return true
    }

    private fun stopPlaybackAudio() {
        val a = playbackAudio ?: return
        playbackAudio = null
        a.stop()
    }

}
