package com.vanta.remote.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import com.vanta.remote.host.HostService
import android.content.Intent
import android.content.res.ColorStateList
import android.database.Cursor
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

import com.vanta.remote.net.AccountClient
import com.vanta.remote.net.FileSender
import com.vanta.remote.net.Link
import com.vanta.remote.net.Proto
import com.vanta.remote.net.RelayClient
import com.vanta.remote.util.AccountStore
import com.vanta.remote.util.FileHistory
import com.vanta.remote.util.History
import com.vanta.remote.util.Util

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.ArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 控制端：连接目标手机，显示画面并把触摸/按键/文字/文件回传。 */
class ControllerActivity : Activity() {

    /** 退出时淡出，和 Flutter 外壳的淡入接上，避免全屏画面硬切。 */
    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private lateinit var root: FrameLayout
    /** 承载画面的容器：整体做缩放/平移，触摸坐标反变换回视频像素 */
    private lateinit var stage: FrameLayout
    private var stageTouch: StageTouch? = null
    private var chrome: ControllerChrome? = null
    private var viewOnly = false
    private lateinit var surface: SurfaceView
    private var recorder: android.media.MediaRecorder? = null
    private var recorderProj: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recordFile: java.io.File? = null
    private var topBar: LinearLayout? = null
    private lateinit var connectPanel: LinearLayout
    private var scrim: View? = null
    private lateinit var statsText: TextView
    private lateinit var statusText: TextView
    private var logText: TextView? = null

    private lateinit var seg: LinearLayout
    private lateinit var lanGroup: LinearLayout
    private lateinit var relayGroup: LinearLayout
    private lateinit var ipEdit: EditText
    private lateinit var portEdit: EditText
    private lateinit var pinEdit: EditText
    private lateinit var relayHostEdit: EditText
    private lateinit var relayPortEdit: EditText
    private lateinit var deviceEdit: EditText
    private lateinit var tlsCheck: CheckBox

    private lateinit var player: VideoPlayer
    private var audioPlayer: AudioPlayer? = null
    /** JPEG 画面（对端是 PC 或没有硬件解码能力时） */
    private var jpegView: ImageView? = null
    private val jpegExec: ExecutorService = Executors.newSingleThreadExecutor()
    /** JPEG 帧的原始尺寸 */
    @Volatile private var jpegW = 0
    @Volatile private var jpegH = 0
    @Volatile private var jpegCount = 0
    @Volatile private var link: Link? = null
    @Volatile private var connected = false
    private var videoW = 0
    /** 0=适应(留黑边) 1=裁剪填充 2=原始像素 */
    private var scaleMode = 0
    private var videoH = 0

    private var lastKeyReq = 0L
    private var lastFrameAt = 0L
    private var configSeq = 0
    private var videoFrames = 0

    private var relayMode = false

    private val sendExec: ExecutorService = Executors.newSingleThreadExecutor()
    private val touchLock = Any()
    private var pendingTouch: ByteArray? = null
    private val urgentTouch = java.util.ArrayDeque<ByteArray>()
    private var lastTarget: Triple<String, Int, String>? = null
    private var reconnectTries = 0

    /* ---- 语音对讲：控制端麦克风上行，被控端播放 ---- */
    private var micOn = false
    private var micRecord: AudioRecord? = null
    private var micThread: Thread? = null
    private var pendingMic = false
    private val REQ_MIC = 0x4D31
    private val REQ_REC = 0x5A13

    /** 工具条「语音」按钮：开/关麦克风对讲 */
    fun toggleMic() {
        if (micOn) {
            stopMic()
            return
        }
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingMic = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startMic()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (pendingMic) startMic()
        } else {
            toastOnUi("没有麦克风权限，语音对讲用不了")
        }
        pendingMic = false
    }

    private fun startMic() {
        if (micOn) return
        if (!connected) {
            toastOnUi("先连接被控端再开语音")
            return
        }
        try {
            val min = AudioRecord.getMinBufferSize(
                16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, if (min > 6400) min else 6400)
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                toastOnUi("麦克风不可用（模拟器可能没有输入设备）")
                return
            }
            rec.startRecording()
            micRecord = rec
            micOn = true
            sendAsync(Proto.T_MIC_ON, byteArrayOf(1))
            val t = Thread(object : Runnable {
                override fun run() {
                    val buf = ByteArray(1280) // 40ms @16k mono pcm16
                    while (micOn && micRecord === rec) {
                        val n = try {
                            rec.read(buf, 0, buf.size)
                        } catch (_: Throwable) {
                            -1
                        }
                        if (n <= 0) {
                            SystemClock.sleep(10)
                            continue
                        }
                        val w = Link.W()
                        w.l(System.nanoTime() / 1000)
                        w.bytes(buf.copyOf(n))
                        sendAsync(Proto.T_MIC_DATA, w.toByteArray())
                    }
                }
            }, "vanta-mic")
            t.isDaemon = true
            micThread = t
            t.start()
            toastOnUi("语音已开，声音会从被控端播出来")
        } catch (t: Throwable) {
            toastOnUi("麦克风启动失败：" + t.message)
        }
    }

    private fun stopMic() {
        if (!micOn) return
        micOn = false
        sendAsync(Proto.T_MIC_ON, byteArrayOf(0))
        val r = micRecord
        micRecord = null
        try {
            if (r != null && r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop()
        } catch (_: Throwable) {
        }
        try {
            r?.release()
        } catch (_: Throwable) {
        }
        toastOnUi("语音已关")
    }
    private var touchScheduled = false

    private var qualityBitrate = 8000000
    private var qualityDivisor = 1
    /** 当前画面编码（0=H.264 1=H.265），用于 HEVC 解码失败时自动回退 */
    private var videoCodec = 0
    private var codecFallbackSent = false
    /** 音频开关（控制端） */
    private var audioWanted = false

    /* ---- 反向拉文件 ---- */
    private var fileSheet: Dialog? = null
    private var fileListBox: LinearLayout? = null
    private var filePathText: TextView? = null
    private var browsePath = ""
    private var pullOut: FileOutputStream? = null
    private var pullName: String? = null
    private var pullSize = 0L
    private var pullGot = 0L
    private var pullStartedAt = 0L

    /** 本次连接成功后要写入历史的记录 */
    private var pendingEntry: History.Entry? = null

    /** 二级返回 */
    private val backTwice = BackTwice()

    /** 弹层里实时刷新的剪贴板内容 */
    private var clipView: TextView? = null

    /** 未出画面时的居中提示 */
    private var placeholder: TextView? = null
    /** 工具条收起/展开按钮 */
    private var barToggle: TextView? = null
    private var barVisible = true
    private val autoHide = Handler(Looper.getMainLooper())
    private val hideBar: Runnable = object : Runnable {
        override fun run() {
            setBarVisible(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        scaleMode = getSharedPreferences("fy", Context.MODE_PRIVATE).getInt("scale_mode", 0)
        super.onCreate(savedInstanceState)
        Ui.initTypefaces(this)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loadQualityPref()

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        stage = FrameLayout(this)
        stage.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

        surface = SurfaceView(this)
        surface.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        surface.getHolder().addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                player.attachSurface(holder.getSurface())
                applyAspect(videoW, videoH)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                player.attachSurface(holder.getSurface())
                applyAspect(videoW, videoH)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                player.detachSurface()
            }
        })
        surface.isClickable = false
        surface.isFocusable = false
        stage.addView(surface)

        /* JPEG 画面层：默认隐藏，收到 JPEG 帧时显示 */
        val jpeg = ImageView(this)
        jpegView = jpeg
        jpeg.scaleType = ImageView.ScaleType.FIT_CENTER
        jpeg.setBackgroundColor(Color.BLACK)
        jpeg.visibility = View.GONE
        stage.addView(jpeg, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(stage)

        /* 顶部悬浮信息条：≋ 地址 · 画质 · fps */
        statsText = Ui.text(this, "", 11.5f, 0xE6F3EFE6.toInt())
        statsText.typeface = Ui.MONO
        statsText.background = Ui.ripple(0x22FFFFFF,
            Ui.stroked(0xCC171C24.toInt(), 0x33F3EFE6, 1f, 999f, this))
        statsText.setPadding(Ui.dp(this, 14f), Ui.dp(this, 8f), Ui.dp(this, 14f), Ui.dp(this, 8f))
        val statLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        statLp.topMargin = Ui.dp(this, 16f)
        root.addView(statsText, statLp)

        val ph = Ui.text(this, "正在建立画面…", 14f, Ui.TEXT_FAINT)
        placeholder = ph
        ph.gravity = Gravity.CENTER
        ph.visibility = View.GONE
        root.addView(ph, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        buildTopBar()
        buildConnectPanel()
        setContentView(root)

        stageTouch = StageTouch(this, root, stage,
            { payload, urgent -> queueTouch(payload, urgent) },
            { link != null && connected && !viewOnly },
            { code -> sendKey(code) })
        stageTouch!!.setVideoSize(videoW, videoH)
        chrome = ControllerChrome(this, root, stage, stageTouch!!)
        chrome!!.attach()

        player = VideoPlayer(object : VideoPlayer.Listener {
            override fun onVideoSize(w: Int, h: Int, rotation: Int) {
                runOnUiThread(object : Runnable {
                    override fun run() {
                        applyAspect(w, h)
                    }
                })
            }

            override fun onStatus(msg: String) {
                runOnUiThread(object : Runnable {
                    override fun run() {
                        logText?.text = msg
                        if (msg.contains("解码器不可用") && videoCodec == 1 && !codecFallbackSent) {
                            codecFallbackSent = true
                            sendAsync(Proto.T_CODEC_REQ, Link.W().i(Proto.CODEC_AVC).toByteArray())
                            logText?.text = "本机不支持 H.265 解码，已请求切回 H.264"
                        }
                    }
                })
            }
        })
        player.start()

        val audio = AudioPlayer(object : AudioPlayer.Listener {
            override fun onStatus(msg: String) {
                runOnUiThread(object : Runnable {
                    override fun run() {
                        logText?.text = msg
                    }
                })
            }
        })
        audioPlayer = audio
        audio.start()

        val prefill = intent.getBooleanExtra("prefill", false)

        val relayHostArg = intent.getStringExtra("relay_host")
        if (relayHostArg != null && relayHostArg.isNotEmpty()) {
            val dev = intent.getStringExtra("device_code")
            val pinArg = intent.getStringExtra("pin")
            val rp = intent.getIntExtra("relay_port", 9000)
            val tls = intent.getBooleanExtra("relay_tls", false)
            setRelayMode(true)
            relayHostEdit.setText(relayHostArg)
            relayPortEdit.setText(rp.toString())
            deviceEdit.setText(dev ?: "")
            tlsCheck.isChecked = tls
            if (pinArg != null) pinEdit.setText(pinArg)
            if (prefill) {
                statusText.setText("已填入历史参数，核对 PIN 后点「连接」")
                statusText.setTextColor(Ui.ACCENT)
            } else {
                doConnectRelay(relayHostArg, rp, dev ?: "", pinArg ?: "", tls)
            }
        }

        val ip = intent.getStringExtra("ip")
        if (ip != null && ip.isNotEmpty()) {
            ipEdit.setText(ip)
            portEdit.setText(intent.getIntExtra("port", 8899).toString())
            val pin = intent.getStringExtra("pin")
            if (pin != null) pinEdit.setText(pin)
            if (prefill) {
                statusText.setText("已填入历史参数，核对 PIN 后点「连接」")
                statusText.setTextColor(Ui.ACCENT)
            } else {
                doConnect(ip, intent.getIntExtra("port", 8899), pin ?: "")
            }
        }
    }

    /* ================= 浮动工具条 ================= */

    private fun buildTopBar() {
        val bar = Ui.column(this)
        topBar = bar
        bar.visibility = View.GONE

        val actionRow = Ui.row(this)
        actionRow.addView(iconTool("↩", "返回", View.OnClickListener { sendKey(KEYCODE_BACK) }))
        actionRow.addView(iconTool("⌂", "主页", View.OnClickListener { sendKey(KEYCODE_HOME) }))
        actionRow.addView(iconTool("▢", "最近", View.OnClickListener { sendKey(KEYCODE_APP_SWITCH) }))
        actionRow.addView(iconTool("✎", "文字", View.OnClickListener { showTextSheet() }))
        actionRow.addView(iconTool("⋯", "更多", View.OnClickListener { showMoreSheet() }))
        bar.addView(actionRow)

        val disconnectBtn = Ui.dangerButton(this, "断开连接", View.OnClickListener {
            disconnect()
            finish()
        })
        val dlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        dlp.topMargin = Ui.dp(this, 10f)
        bar.addView(disconnectBtn, dlp)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.leftMargin = Ui.dp(this, 14f)
        lp.rightMargin = Ui.dp(this, 14f)
        lp.bottomMargin = Ui.dp(this, 16f)
        root.addView(bar, lp)

        // 左上角圆形开关：收起/展开工具条，避免工具条长期挡住画面
        val toggle = Ui.text(this, "≡", 18f, Ui.TEXT)
        barToggle = toggle
        toggle.gravity = Gravity.CENTER
        toggle.background = Ui.ripple(0x33FFFFFF,
            Ui.stroked(0xCC10161D.toInt(), 0x33FFFFFF, 1f, 999f, this))
        toggle.isClickable = true
        toggle.setOnClickListener(View.OnClickListener { setBarVisible(!barVisible) })
        val ts = Ui.dp(this, 42f)
        val tlp = FrameLayout.LayoutParams(ts, ts,
            Gravity.TOP or Gravity.START)
        tlp.leftMargin = Ui.dp(this, 14f)
        tlp.topMargin = Ui.dp(this, 14f)
        toggle.visibility = View.GONE
        root.addView(toggle, tlp)
    }

    /** 会话底栏的图标按钮（等分宽度）。 */
    private fun iconTool(glyph: String, label: String, l: View.OnClickListener): View {
        val b = Ui.iconButton(this, glyph, label, l)
        val lp = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.rightMargin = Ui.dp(this, 6f)
        b.layoutParams = lp
        return b
    }

    /**
     * 工具条显示/隐藏（隐藏后画面顶部区域可正常触摸）。
     *
     * 关键：显示时必须同时把 visibility 设回 VISIBLE —— 只做 alpha 动画的话，
     * 之前被设成 INVISIBLE 的工具条永远回不来，按钮也就点不到了。
     */
    private fun setBarVisible(visible: Boolean) {
        backTwice.reset()
        chrome?.setVisible(visible)
        barVisible = visible
        val bar = topBar ?: return
        autoHide.removeCallbacks(hideBar)
        if (visible) {
            backTwice.reset()
            bar.visibility = View.VISIBLE
            bar.alpha = 0f
            bar.animate().alpha(1f).setDuration(160L).start()
            autoHide.postDelayed(hideBar, 6000L)
        } else {
            bar.animate().alpha(0f).setDuration(160L)
                .withEndAction(object : Runnable {
                    override fun run() {
                        bar.visibility = View.INVISIBLE
                    }
                }).start()
        }
    }

    private fun showToolbarWithAutoHide() {
        chrome?.setVisible(true)
    }

    private fun toolButton(label: String, color: Int, l: View.OnClickListener): TextView {
        val t = Ui.text(this, label, 13f, color)
        t.typeface = Ui.SANS_MED
        t.gravity = Gravity.CENTER
        t.setPadding(Ui.dp(this, 13f), Ui.dp(this, 11f), Ui.dp(this, 13f), Ui.dp(this, 11f))
        t.background = Ui.ripple(0x33FFFFFF, Ui.solid(0x00000000, 999f, this))
        t.isClickable = true
        t.setOnClickListener(l)
        return t
    }

    /** 小窗播放：切到画中画，一直看被控端画面 */
    fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) {
            toastOnUi("小窗需要 Android 8.0 以上")
            return
        }
        try {
            val w = if (videoW > 0) videoW else 16
            val h = if (videoH > 0) videoH else 9
            val p = android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational(w, h))
                .build()
            enterPictureInPictureMode(p)
        } catch (t: Throwable) {
            toastOnUi("小窗不可用：" + t.message)
        }
    }

    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        try {
            chrome?.setVisible(!isInPip)
        } catch (_: Throwable) {
        }
    }

    /* ================= 手柄映射：手柄当键鼠用 ================= */

    private var lastPadAt = 0L
    private var padToastShown = false
    private var padFps = 0
    private var padKbps = 0

    private fun padKey(keyCode: Int): Int = when (keyCode) {
        android.view.KeyEvent.KEYCODE_BUTTON_A -> 66      // A = 确认/回车
        android.view.KeyEvent.KEYCODE_BUTTON_B -> 4       // B = 返回
        android.view.KeyEvent.KEYCODE_BUTTON_X -> 3       // X = 主屏
        android.view.KeyEvent.KEYCODE_BUTTON_Y -> 187     // Y = 最近任务
        android.view.KeyEvent.KEYCODE_BUTTON_L1 -> 24     // L1 = 音量+
        android.view.KeyEvent.KEYCODE_BUTTON_R1 -> 25     // R1 = 音量-
        android.view.KeyEvent.KEYCODE_BUTTON_START -> 66  // Start = 回车
        android.view.KeyEvent.KEYCODE_DPAD_UP -> 19
        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 20
        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> 21
        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 22
        else -> 0
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val mapped = padKey(keyCode)
        if (mapped != 0 && connected) {
            if (!padToastShown) {
                padToastShown = true
                toastOnUi("手柄已接管：A 确认 / B 返回 / 摇杆方向键")
            }
            if (event.repeatCount == 0 || keyCode in 19..22) {
                sendKey(mapped)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (padKey(keyCode) != 0 && connected) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (connected && (event.source and android.view.InputDevice.SOURCE_JOYSTICK) ==
            android.view.InputDevice.SOURCE_JOYSTICK) {
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            val now = SystemClock.uptimeMillis()
            if (now - lastPadAt >= 140L) {
                val dead = 0.55f
                val k = when {
                    kotlin.math.abs(x) < dead && kotlin.math.abs(y) < dead -> 0
                    kotlin.math.abs(x) > kotlin.math.abs(y) -> if (x > 0) 22 else 21
                    else -> if (y > 0) 20 else 19
                }
                if (k != 0) {
                    lastPadAt = now
                    sendKey(k)
                    return true
                }
            }
            if (kotlin.math.abs(x) < 0.05f && kotlin.math.abs(y) < 0.05f) lastPadAt = 0L
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    /** 连接质量面板：被控端每秒上报的 fps/码率 + 分辨率 */
    private fun showQualityPanel() {
        val box = Ui.column(this)
        box.addView(Ui.kicker(this, "实时指标"))
        val tv = Ui.text(this, "", 15f, 0xFFD8E6E0.toInt())
        tv.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        tv.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 8f))
        box.addView(tv)
        box.addView(Ui.faint(this, "数据由被控端每秒统计一次；卡顿优先看码率和帧率。"))
        val d = Ui.sheet(this, "连接质量", box)
        val h = Handler(Looper.getMainLooper())
        val upd = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                tv.text = "分辨率：" + videoW + "×" + videoH +
                    "\n帧率：" + padFps + " fps" +
                    "\n码率：" + padKbps + " kbps" +
                    "\n解码：" + (if (videoCodec == Proto.CODEC_HEVC) "H.265" else "H.264") +
                    "\n状态：" + (if (connected) "已连接" else "已断开")
                h.postDelayed(this, 500L)
            }
        }
        h.post(upd)
        d.setOnDismissListener { h.removeCallbacks(upd) }
        d.show()
    }

    internal fun showMoreSheet() {
        val box = Ui.column(this)
        val holder = arrayOfNulls<Dialog>(1)

        val ctlTitle = Ui.kicker(this, "遥控键")
        box.addView(ctlTitle)
        val pads = arrayOf("音量 +" to 24, "音量 -" to 25, "电源" to 26,
            "返回" to 4, "主屏" to 3, "最近" to 187)
        val padsRow = Ui.row(this)
        padsRow.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 10f))
        for ((label, code) in pads) {
            val b = Ui.secondaryButton(this, label, View.OnClickListener {
                holder[0]?.dismiss()
                sendKey(code)
            })
            val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f)
            lp.rightMargin = Ui.dp(this, 6f)
            padsRow.addView(b, lp)
        }
        box.addView(padsRow, Ui.lpMatchWrap())
        box.addView(Ui.sheetItem(this, "剪贴板", "读取被控端剪贴板 / 写入文字", false,
            View.OnClickListener {
                holder[0]?.dismiss()
                showClipboardSheet()
            }))
        box.addView(Ui.sheetItem(this, "发送文件", "把本机文件推送到被控端", false,
            View.OnClickListener {
                holder[0]?.dismiss()
                pickFile()
            }))
        box.addView(Ui.sheetItem(this, "拉取文件", "浏览被控端目录并下载到本机", false,
            View.OnClickListener {
                holder[0]?.dismiss()
                showFileSheet()
            }))
        box.addView(Ui.sheetItem(this, "画质 / 码率", "当前：" + curQualityLabel(), false,
            View.OnClickListener {
                holder[0]?.dismiss()
                showQualitySheet()
            }))
        box.addView(Ui.sheetItem(this, "小窗播放", "画中画，边看画面边用别的应用", false,
            View.OnClickListener {
                holder[0]?.dismiss()
                enterPip()
            }))
        box.addView(Ui.sheetItem(this, "连接质量", "帧率 / 码率 / 分辨率实时刷新", false,
            View.OnClickListener {
                holder[0]?.dismiss()
                showQualityPanel()
            }))
        box.addView(Ui.sheetItem(this, if (recorder != null) "停止录制" else "录制会话",
            "把正在观看的画面录成本机 mp4", recorder != null) { toggleRecording() })
        box.addView(Ui.sheetItem(this, "画面缩放", "当前：" + scaleModeLabel(), false,
                object : View.OnClickListener {
                    override fun onClick(v: View) {
                        holder[0]?.dismiss()
                        scaleMode = (scaleMode + 1) % 3
                        getSharedPreferences("fy", Context.MODE_PRIVATE).edit().putInt("scale_mode", scaleMode).apply()
                        applyAspect(videoW, videoH)
                        toastOnUi("画面缩放：" + scaleModeLabel())
                    }
                }))
        box.addView(Ui.sheetItem(this, "观看模式", "只看画面与声音，屏蔽本机输入", isViewOnly(),
            View.OnClickListener {
                holder[0]?.dismiss()
                setViewOnly(!isViewOnly())
            }))
        val d = Ui.sheet(this, "更多操作", box)
        holder[0] = d
        d.show()
    }

    /* ================= 连接面板 ================= */

    private fun buildConnectPanel() {
        val sc = View(this)
        scrim = sc
        sc.setBackgroundColor(0xCC05080B.toInt())
        root.addView(sc, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        connectPanel = Ui.column(this)
        connectPanel.background = Ui.stroked(Ui.SURFACE, Ui.STROKE, 1f, 24f, this)
        val pad = Ui.dp(this, 20f)
        connectPanel.setPadding(pad, pad, pad, pad)

        connectPanel.addView(Ui.kicker(this, "VANTA"))
        val title = Ui.hero(this, "连接被控端")
        title.setPadding(0, Ui.dp(this, 4f), 0, 0)
        connectPanel.addView(title)
        val sub = Ui.text(this, "填好地址和 PIN，点下面「连接」", 12.5f, Ui.TEXT_DIM)
        sub.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 16f))
        connectPanel.addView(sub)

        seg = Ui.segmented(this, arrayOf("局域网直连", "公网中继"), 0) { index ->
            setRelayMode(index == 1)
        }
        connectPanel.addView(seg)

        lanGroup = Ui.column(this)
        lanGroup.setPadding(0, Ui.dp(this, 16f), 0, 0)
        lanGroup.addView(Ui.caption(this, "地址"))
        ipEdit = Ui.input(this, "192.168.1.23")
        ipEdit.setText(pref("ip", ""))
        lanGroup.addView(ipEdit)

        val lanPortRow = Ui.row(this)
        lanPortRow.setPadding(0, Ui.dp(this, 12f), 0, 0)
        val lanPortCol = Ui.column(this)
        lanPortCol.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lanPortCol.addView(Ui.caption(this, "端口"))
        portEdit = Ui.input(this, "8899")
        portEdit.inputType = InputType.TYPE_CLASS_NUMBER
        portEdit.setText(getSharedPreferences("fy", Context.MODE_PRIVATE).getInt("port", 8899).toString())
        lanPortCol.addView(portEdit)
        lanPortRow.addView(lanPortCol)
        lanGroup.addView(lanPortRow)
        connectPanel.addView(lanGroup)

        relayGroup = Ui.column(this)
        relayGroup.setPadding(0, Ui.dp(this, 16f), 0, 0)
        relayGroup.addView(Ui.caption(this, "中继地址"))
        relayHostEdit = Ui.input(this, "relay.example.com")
        relayHostEdit.setText(pref("relay_host", ""))
        relayGroup.addView(relayHostEdit)

        val relayRow = Ui.row(this)
        relayRow.setPadding(0, Ui.dp(this, 12f), 0, 0)
        val relayPortCol = Ui.column(this)
        relayPortCol.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        relayPortCol.addView(Ui.caption(this, "端口"))
        relayPortEdit = Ui.input(this, "9000")
        relayPortEdit.inputType = InputType.TYPE_CLASS_NUMBER
        relayPortEdit.setText(getSharedPreferences("fy", Context.MODE_PRIVATE).getInt("relay_port", 9000).toString())
        relayPortCol.addView(relayPortEdit)
        relayRow.addView(relayPortCol)
        val relayDevCol = Ui.column(this)
        relayDevCol.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        relayDevCol.addView(Ui.caption(this, "设备码"))
        deviceEdit = Ui.input(this, "6 位设备码")
        deviceEdit.inputType = InputType.TYPE_CLASS_NUMBER
        deviceEdit.setText(pref("device_code", ""))
        relayDevCol.addView(deviceEdit)
        val devlp = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        devlp.leftMargin = Ui.dp(this, 12f)
        relayDevCol.layoutParams = devlp
        relayRow.addView(relayDevCol)
        relayGroup.addView(relayRow)

        tlsCheck = CheckBox(this)
        tlsCheck.setText("使用 TLS 加密")
        tlsCheck.setTextColor(Ui.TEXT)
        tlsCheck.setTextSize(13f)
        tlsCheck.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT))
        tlsCheck.isChecked = getSharedPreferences("fy", Context.MODE_PRIVATE).getBoolean("relay_tls", true)
        tlsCheck.setPadding(0, Ui.dp(this, 12f), 0, 0)
        relayGroup.addView(tlsCheck)
        connectPanel.addView(relayGroup)

        val histRow = Ui.row(this)
        histRow.gravity = Gravity.END
        histRow.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 4f))
        val histBtn = Ui.text(this, "从历史选择 ›", 12.5f, Ui.ACCENT)
        histBtn.typeface = Ui.SANS_MED
        histBtn.setPadding(Ui.dp(this, 8f), Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        histBtn.isClickable = true
        histBtn.setOnClickListener {
            HistorySheet.show(this@ControllerActivity, object : HistorySheet.Pick {
                override fun onPick(e: History.Entry) {
                    applyHistory(e)
                }
            }, null)
        }
        histRow.addView(histBtn)
        connectPanel.addView(histRow)

        connectPanel.addView(Ui.caption(this, "PIN"))
        pinEdit = Ui.input(this, "被控端界面显示的 PIN")
        pinEdit.inputType = InputType.TYPE_CLASS_NUMBER
        pinEdit.setFilters(arrayOf<InputFilter>(InputFilter.LengthFilter(8)))
        connectPanel.addView(pinEdit)

        val connect = Ui.primaryButton(this, "连接") { onConnectClick() }
        val clp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52f))
        clp.topMargin = Ui.dp(this, 8f)
        connect.layoutParams = clp
        connectPanel.addView(connect)

        statusText = Ui.text(this, "", 12.5f, Ui.WARN)
        statusText.setPadding(0, Ui.dp(this, 12f), 0, 0)
        connectPanel.addView(statusText)

        val log = Ui.text(this, "", 11f, Ui.TEXT_FAINT)
        logText = log
        log.setPadding(0, Ui.dp(this, 6f), 0, 0)
        connectPanel.addView(log)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER)
        lp.leftMargin = Ui.dp(this, 18f)
        lp.rightMargin = Ui.dp(this, 18f)
        root.addView(connectPanel, lp)

        setRelayMode("relay" == pref("ctrl_mode", "lan"))
    }

    private fun setRelayMode(relay: Boolean) {
        relayMode = relay
        Ui.setSegmentSelected(seg, if (relay) 1 else 0)
        lanGroup.visibility = if (relay) View.GONE else View.VISIBLE
        relayGroup.visibility = if (relay) View.VISIBLE else View.GONE
        getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
            .putString("ctrl_mode", if (relay) "relay" else "lan").apply()
    }

    private fun pref(key: String, def: String): String =
        getSharedPreferences("fy", Context.MODE_PRIVATE).getString(key, def) ?: def

    /** 把历史记录回填到表单（不自动连接：PIN 每次启动会变）。 */
    private fun applyHistory(e: History.Entry) {
        val relay = History.MODE_RELAY == e.mode
        setRelayMode(relay)
        if (relay) {
            relayHostEdit.setText(e.host)
            relayPortEdit.setText(e.port.toString())
            deviceEdit.setText(e.deviceCode)
            tlsCheck.isChecked = e.tls
        } else {
            ipEdit.setText(e.host)
            portEdit.setText(e.port.toString())
        }
        pinEdit.setText(e.pin)
        statusText.setText("已填入历史参数，PIN 请核对后点「连接」")
        statusText.setTextColor(Ui.ACCENT)
    }

    private fun onConnectClick() {
        val pin = pinEdit.text.toString().trim()
        if (relayMode) {
            val rh = relayHostEdit.text.toString().trim()
            val dev = deviceEdit.text.toString().trim()
            if (rh.isEmpty() || dev.isEmpty()) {
                statusText.setText("请填写中继地址与设备码")
                statusText.setTextColor(Ui.ERR)
                return
            }
            var rp = 9000
            try {
                rp = Integer.parseInt(relayPortEdit.text.toString().trim())
            } catch (_: Throwable) {
                rp = 9000
            }
            val tls = tlsCheck.isChecked
            getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                .putString("relay_host", rh).putInt("relay_port", rp)
                .putString("device_code", dev).putBoolean("relay_tls", tls).apply()
            doConnectRelay(rh, rp, dev, pin, tls)
            return
        }
        val ip = ipEdit.text.toString().trim()
        if (ip.isEmpty()) {
            statusText.setText("请填写被控端 IP")
            statusText.setTextColor(Ui.ERR)
            return
        }
        var port = 8899
        try {
            port = Integer.parseInt(portEdit.text.toString().trim())
        } catch (_: Throwable) {
            port = 8899
        }
        getSharedPreferences("fy", Context.MODE_PRIVATE).edit().putString("ip", ip).putInt("port", port).apply()
        doConnect(ip, port, pin)
    }

    /* ================= 画质 ================= */

    private fun loadQualityPref() {
        qualityBitrate = getSharedPreferences("fy", Context.MODE_PRIVATE).getInt("bitrate", 8000000)
        qualityDivisor = getSharedPreferences("fy", Context.MODE_PRIVATE).getInt("divisor", 1)
    }

    private fun curQualityLabel(): String {
        for (p in QUALITY_PRESETS) {
            if (p[2].toInt() == qualityBitrate && p[3].toInt() == qualityDivisor) {
                return p[0] + " · " + p[1]
            }
        }
        return (qualityBitrate / 1000).toString() + " Mbps"
    }

    private fun showQualitySheet() {
        val box = Ui.column(this)
        val holder = arrayOfNulls<Dialog>(1)
        for (preset in QUALITY_PRESETS) {
            val br = preset[2].toInt()
            val dv = preset[3].toInt()
            val checked = br == qualityBitrate && dv == qualityDivisor
            box.addView(Ui.sheetItem(this, (if (checked) "✓ " else "") + preset[0], preset[1], checked,
                View.OnClickListener {
                    qualityBitrate = br
                    qualityDivisor = dv
                    getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                        .putInt("bitrate", br).putInt("divisor", dv).apply()
                    applyQuality()
                    holder[0]?.dismiss()
                }))
        }
        box.addView(Ui.divider(this))
        box.addView(Ui.sheetItem(this, (if (videoCodec == 1) "✓ " else "") + "H.265 编码（更省带宽）",
            "需要被控端 root；不支持时自动回退 H.264", videoCodec == 1,
            View.OnClickListener {
                sendAsync(Proto.T_CODEC_REQ, Link.W().i(Proto.CODEC_HEVC).toByteArray())
                toastOnUi("已请求 H.265 编码")
                holder[0]?.dismiss()
            }))
        box.addView(Ui.sheetItem(this, (if (videoCodec == 0) "✓ " else "") + "H.264 编码（兼容性最好）",
            "所有设备都支持", videoCodec == 0,
            View.OnClickListener {
                sendAsync(Proto.T_CODEC_REQ, Link.W().i(Proto.CODEC_AVC).toByteArray())
                toastOnUi("已请求 H.264 编码")
                holder[0]?.dismiss()
            }))
        box.addView(Ui.divider(this))
        box.addView(Ui.sheetItem(this, (if (audioWanted) "✓ " else "") + "转发被控端声音",
            "采集被控端系统声音（需 root）", audioWanted,
            View.OnClickListener {
                audioWanted = !audioWanted
                sendAsync(Proto.T_AUDIO_ON, Link.W().i(if (audioWanted) 1 else 0).toByteArray())
                toastOnUi(if (audioWanted) "已请求音频转发" else "已关闭音频转发")
                holder[0]?.dismiss()
            }))
        val d = Ui.sheet(this, "画质 / 码率", box)
        holder[0] = d
        d.show()
    }

    private fun applyQuality() {
        if (link == null || !connected) return
        val w = Link.W()
        w.i(qualityBitrate).i(qualityDivisor)
        sendAsync(Proto.T_QUALITY, w.toByteArray())
        toastOnUi("画质：" + curQualityLabel())
    }

    /* ================= 剪贴板 ================= */

    private fun showClipboardSheet() {
        val box = Ui.column(this)
        val cv = Ui.text(this, "（点下方按钮读取被控端剪贴板）", 13f, Ui.TEXT_DIM)
        clipView = cv
        cv.setTextIsSelectable(true)
        cv.background = Ui.solid(0xFF0A0E13.toInt(), 14f, this)
        cv.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
        cv.maxHeight = Ui.dp(this, 130f)
        cv.isVerticalScrollBarEnabled = true
        box.addView(cv)

        val rowRead = Ui.row(this)
        rowRead.setPadding(0, Ui.dp(this, 12f), 0, 0)
        rowRead.addView(Ui.secondaryButton(this, "读取被控端剪贴板", object : View.OnClickListener {
            override fun onClick(v: View) {
                if (link == null || !connected) return
                clipView?.text = "读取中…"
                sendAsync(Proto.T_CLIP_GET, ByteArray(0))
            }
        }))
        box.addView(rowRead)

        val div = Ui.caption(this, "写入被控端")
        div.setPadding(0, Ui.dp(this, 16f), 0, Ui.dp(this, 8f))
        box.addView(div)

        val input = Ui.input(this, "要写入被控端的文字")
        input.setSingleLine(false)
        input.setMinLines(2)
        box.addView(input)

        val rowBtns = Ui.row(this)
        val paste = Ui.primaryButton(this, "写入并粘贴", object : View.OnClickListener {
            override fun onClick(v: View) {
                val text = input.text.toString()
                if (link == null || !connected || text.isEmpty()) return
                val w = Link.W()
                w.utf(text)
                sendAsync(Proto.T_TEXT, w.toByteArray())
                toastOnUi("已发送")
            }
        })
        val setOnly = Ui.secondaryButton(this, "仅写入剪贴板", object : View.OnClickListener {
            override fun onClick(v: View) {
                val text = input.text.toString()
                if (link == null || !connected || text.isEmpty()) return
                val w = Link.W()
                w.utf(text)
                sendAsync(Proto.T_CLIP_SET, w.toByteArray())
                toastOnUi("已写入剪贴板")
            }
        })
        val half1 = LinearLayout.LayoutParams(0, Ui.dp(this, 48f), 1f)
        half1.rightMargin = Ui.dp(this, 6f)
        paste.layoutParams = half1
        setOnly.layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this, 48f), 1f)
        rowBtns.addView(paste)
        rowBtns.addView(setOnly)
        box.addView(rowBtns)

        Ui.sheet(this, "剪贴板", box).show()
    }

    /* ================= 文件 ================= */

    private fun pickFile() {
        if (link == null || !connected) {
            toastOnUi("还没连接")
            return
        }
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.setType("*/*")
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            startActivityForResult(i, REQ_PICK_FILE)
        } catch (t: Throwable) {
            toastOnUi("无法打开文件选择器: " + t)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_REC) {
            handleRecordResult(resultCode, data)
            return
        }
        if (requestCode != REQ_PICK_FILE || resultCode != Activity.RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val clip = data.getClipData()
        if (clip != null) {
            for (i in 0 until clip.getItemCount()) {
                uris.add(clip.getItemAt(i).getUri())
            }
        } else {
            val single = data.getData()
            if (single != null) {
                uris.add(single)
            }
        }
        if (uris.isNotEmpty()) sendFiles(uris)
    }

    private fun sendFiles(uris: List<Uri>) {
        sendExec.execute(object : Runnable {
            override fun run() {
                for (uri in uris) {
                    val name = queryName(uri)
                    val size = querySize(uri)
                    var input: InputStream? = null
                    try {
                        input = contentResolver.openInputStream(uri)
                        if (input == null) {
                            toastOnUi("打不开文件: " + name)
                            continue
                        }
                        toastOnUi("开始发送: " + name)
                        val lk = link ?: throw IllegalStateException("链路未建立")
                        FileSender.send(lk, name, input, size, object : FileSender.Listener {
                            override fun onProgress(n: String?, sent: Long, total: Long) {
                                val pct = (sent * 100 / Math.max(1L, total)).toInt()
                                runOnUiThread(object : Runnable {
                                    override fun run() {
                                        statsText.setText("发送 " + name + " " + pct + "%")
                                    }
                                })
                            }

                            override fun onDone(n: String?, ok: Boolean, msg: String) {
                                toastOnUi(if (ok) "发送完成: " + n else "发送失败: " + msg)
                            }
                        })
                    } catch (t: Throwable) {
                        toastOnUi("发送失败: " + t)
                    } finally {
                        try {
                            input?.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        })
    }

    private fun queryName(uri: Uri): String {
        var c: Cursor? = null
        try {
            c = contentResolver.query(uri, null, null, null, null)
            if (c != null && c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val n = c.getString(idx)
                    if (n != null && n.isNotEmpty()) return n
                }
            }
        } catch (_: Throwable) {
        } finally {
            c?.close()
        }
        val p = uri.lastPathSegment
        return p ?: "file"
    }

    private fun querySize(uri: Uri): Long {
        var c: Cursor? = null
        try {
            c = contentResolver.query(uri, null, null, null, null)
            if (c != null && c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
            }
        } catch (_: Throwable) {
        } finally {
            c?.close()
        }
        return -1
    }

    internal fun toastOnUi(msg: String) {
        runOnUiThread(object : Runnable {
            override fun run() {
                Toast.makeText(this@ControllerActivity, msg, Toast.LENGTH_SHORT).show()
            }
        })
    }

    /* ================= 文字输入 ================= */

    private fun showTextSheet() {
        val box = Ui.column(this)
        val input = Ui.input(this, "要输入到被控端的文字")
        input.setSingleLine(false)
        input.setMinLines(2)
        box.addView(input)
        val send = Ui.primaryButton(this, "发送到被控端", object : View.OnClickListener {
            override fun onClick(v: View) {
                if (!connected) return
                val text = input.text.toString()
                if (text.isEmpty()) return
                val w = Link.W()
                w.utf(text)
                sendAsync(Proto.T_TEXT, w.toByteArray())
                toastOnUi("已发送")
            }
        })
        val slp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f))
        slp.topMargin = Ui.dp(this, 8f)
        send.layoutParams = slp
        box.addView(send)
        Ui.sheet(this, "发送文字", box).show()
    }

    /* ================= 连接逻辑 ================= */

    private fun doConnect(ip: String, port: Int, pin: String) {
        lastTarget = Triple(ip, port, pin)
        val entry = History.Entry()
        entry.mode = History.MODE_LAN
        entry.host = ip
        entry.port = port
        entry.pin = pin
        pendingEntry = entry
        statusText.setText("正在连接 " + ip + ":" + port + " …")
        statusText.setTextColor(Ui.WARN)
        Thread(object : Runnable {
            override fun run() {
                var socket: Socket? = null
                try {
                    val s = Socket()
                    socket = s
                    s.connect(InetSocketAddress(ip, port), 8000)
                    s.setTcpNoDelay(true)
                    completeHandshake(s, pin, ip + ":" + port)
                } catch (t: Throwable) {
                    failConnect(t, socket)
                }
            }
        }, "fy-connect").start()
    }

    private fun doConnectRelay(host: String, port: Int, device: String,
                               pin: String, tls: Boolean) {
        val entry = History.Entry()
        entry.mode = History.MODE_RELAY
        entry.host = host
        entry.port = port
        entry.deviceCode = device
        entry.tls = tls
        entry.pin = pin
        pendingEntry = entry
        statusText.setText("正在连接中继 " + host + ":" + port + " …")
        statusText.setTextColor(Ui.WARN)
        Thread(object : Runnable {
            override fun run() {
                var socket: Socket? = null
                try {
                    // 同账号免 PIN：已登录时用服务端 lookup 校验并取回该设备当前的 verify_code
                    // （被控端握手与中继登记都用它），用户无需输入验证码。
                    var usePin = pin
                    val acct = AccountStore.load(this@ControllerActivity)
                    if (acct.loggedIn() && acct.token.isNotEmpty()) {
                        try {
                            val v = AccountClient.lookup(acct.token, device, pin)
                            if (v.isNotEmpty()) usePin = v
                        } catch (t: Throwable) {
                            // 未填验证码且校验失败（跨账号/设备不存在）时提示真实原因
                            if (usePin.isEmpty()) throw t
                        }
                    }
                    val storedFp = getSharedPreferences("fy", Context.MODE_PRIVATE)
                        .getString("relay_fp", null)
                    val o = RelayClient.open(host, port, tls, storedFp, 10000)
                    val s = o.socket
                    socket = s
                    if (o.fingerprint != null && storedFp == null) {
                        getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                            .putString("relay_fp", o.fingerprint).apply()
                        Log.i("FYCtl", "已记住中继证书指纹: " + o.fingerprint)
                    }
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            statusText.setText("已连上中继，正在与设备配对…")
                        }
                    })
                    RelayClient.pair(s, "ctrl", device, usePin, Util.deviceName(), 20000)
                    completeHandshake(s, usePin, "中继 " + host)
                } catch (e: RelayClient.PinMismatchException) {
                    handleFpMismatch(e, socket)
                } catch (t: Throwable) {
                    failConnect(t, socket)
                }
            }
        }, "fy-connect-relay").start()
    }

    private fun completeHandshake(socket: Socket, pin: String, label: String) {
        val l = Link(socket)
        l.setTimeout(8000)
        val hello = Link.W()
        hello.i(Proto.VERSION).utf(Util.deviceName()).utf(pin)
        l.send(Proto.T_HELLO, hello.toByteArray())
        val f = l.read()
        if (f.type != Proto.T_HELLO_RESP) throw IOException("握手响应异常: " + Proto.typeName(f.type))
        val r = Link.R(f.data)
        val status = r.i()
        val device = r.utf()
        r.i()
        r.i()
        r.i()
        r.i()
        val msg = r.utf()
        if (status != Proto.ST_OK) {
            throw IOException(Proto.statusName(status) + (if (msg.isNotEmpty()) " · " + msg else ""))
        }
        l.setTimeout(0)
        link = l
        connected = true
        Log.i("FYCtl", "connected via " + label + " dev=" + device)
        val pe = pendingEntry
        if (pe != null) {
            pe.deviceName = device
            pe.pin = pin
            History.remember(this@ControllerActivity, pe)
        }
        val where = label
        runOnUiThread(object : Runnable {
            override fun run() {
                hideConnectPanel()
                enterImmersive()
                statusText.setText("已连接 " + device)
                statsText.setText("已连接 · " + where)
                placeholder?.visibility = View.VISIBLE
                barToggle?.visibility = View.VISIBLE
            }
        })
        applyQuality()
        startKeepAlive(l)
        reconnectTries = 0
        try {
            readLoop(l)
        } catch (io: IOException) {
            if (connected && link === l) {
                reconnectAfterDrop(io)
            } else {
                throw io
            }
        }
    }

    /**
     * 意外掉线（网络抖动 / 被控端重启）时自动重连：最多 3 次、每次间隔 2 秒。
     * 用户主动断开不会走到这里——disconnect() 先把 connected 置 false，readLoop 正常退出。
     */
    private fun reconnectAfterDrop(t: Throwable) {
        connected = false
        Log.w("FYCtl", "connection dropped, try reconnect " + reconnectTries, t)
        val last = lastTarget
        if (reconnectTries >= 3 || last == null) {
            failConnect(t, null)
            return
        }
        reconnectTries++
        val n = reconnectTries
        runOnUiThread(object : Runnable {
            override fun run() {
                statusText.setText("连接断开，2 秒后重连（第 " + n + "/3 次）")
                statusText.setTextColor(Ui.WARN)
            }
        })
        Thread(object : Runnable {
            override fun run() {
                try {
                    Thread.sleep(2000L)
                } catch (_: InterruptedException) {
                    return
                }
                doConnect(last.first, last.second, last.third)
            }
        }, "vanta-reconnect").start()
    }

    /**
     * 心跳保活：被控端要求控制端 30 秒内必须有消息，否则判定"无响应"并停止采集，
     * 控制端画面就卡在最后一帧。空闲时每 8 秒发一次 PING。
     */
    private fun startKeepAlive(l: Link) {
        val t = Thread(object : Runnable {
            override fun run() {
                while (connected && link === l) {
                    try {
                        Thread.sleep(8000L)
                    } catch (_: InterruptedException) {
                        return
                    }
                    if (!connected || link !== l) return
                    try {
                        l.send(Proto.T_PING, ByteArray(0))
                    } catch (_: Throwable) {
                        return
                    }
                }
            }
        }, "vanta-keepalive")
        t.isDaemon = true
        t.start()
    }

    private fun hideConnectPanel() {
        connectPanel.animate().alpha(0f).translationY(Ui.dp(this, 24f).toFloat()).setDuration(180L)
            .withEndAction(object : Runnable {
                override fun run() {
                    connectPanel.visibility = View.GONE
                }
            }).start()
        val sc = scrim
        if (sc != null) {
            sc.animate().alpha(0f).setDuration(180L).withEndAction(object : Runnable {
                override fun run() {
                    sc.visibility = View.GONE
                }
            }).start()
        }
        showToolbarWithAutoHide()
    }

    private fun showConnectPanel() {
        exitImmersive()
        connectPanel.visibility = View.VISIBLE
        connectPanel.alpha = 0f
        connectPanel.translationY = Ui.dp(this, 24f).toFloat()
        connectPanel.animate().alpha(1f).translationY(0f).setDuration(180L).start()
        val sc = scrim
        if (sc != null) {
            sc.visibility = View.VISIBLE
            sc.alpha = 0f
            sc.animate().alpha(1f).setDuration(180L).start()
        }
        topBar?.visibility = View.GONE
        barToggle?.visibility = View.GONE
        placeholder?.visibility = View.GONE
    }

    private fun failConnect(t: Throwable, socket: Socket?) {
        connected = false
        Log.w("FYCtl", "connect failed", t)
        val reason = t.message ?: t.toString()
        runOnUiThread(object : Runnable {
            override fun run() {
                exitImmersive()
                statusText.setText("连接失败：" + reason)
                statusText.setTextColor(Ui.ERR)
                showConnectPanel()
                statsText.setText("未连接")
            }
        })
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
    }

    private fun handleFpMismatch(e: RelayClient.PinMismatchException, socket: Socket?) {
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        runOnUiThread(object : Runnable {
            override fun run() {
                statusText.setText("中继证书指纹不匹配，已断开")
                statusText.setTextColor(Ui.ERR)
                showConnectPanel()
                val dpi = resources.displayMetrics.density
                val box = Ui.column(this@ControllerActivity)
                box.addView(Ui.text(this@ControllerActivity,
                    "换过中继证书时会这样；也可能是有人在做中间人。", 13f, Ui.TEXT_DIM))
                val exp = Ui.mono(this@ControllerActivity, "已记住\n" + e.expected, 10.5f, Ui.TEXT_FAINT)
                exp.setPadding(0, (12 * dpi).toInt(), 0, 0)
                box.addView(exp)
                val act = Ui.mono(this@ControllerActivity, "服务器出示\n" + e.actual, 10.5f, Ui.WARN)
                act.setPadding(0, (10 * dpi).toInt(), 0, (14 * dpi).toInt())
                box.addView(act)
                val d = Ui.sheet(this@ControllerActivity, "中继证书指纹不匹配", box)
                val trust = Ui.primaryButton(this@ControllerActivity, "信任新证书",
                    object : View.OnClickListener {
                        override fun onClick(v: View) {
                            getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                                .putString("relay_fp", e.actual).apply()
                            statusText.setText("已更新指纹，请再点一次「连接」")
                            statusText.setTextColor(Ui.WARN)
                            d.dismiss()
                        }
                    })
                val tlp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, (48 * dpi).toInt())
                tlp.topMargin = (8 * dpi).toInt()
                trust.layoutParams = tlp
                box.addView(trust)
                d.show()
            }
        })
    }

    private fun readLoop(l: Link) {
        while (connected) {
            val f = l.read()
            val r = Link.R(f.data)
            when (f.type) {
                Proto.T_JPEG_FRAME -> {
                    val jw = r.i()
                    val jh = r.i()
                    r.l()
                    val data = r.bytes()
                    jpegW = jw
                    jpegH = jh
                    if (jw > 0 && jh > 0 && (jw != videoW || jh != videoH)) {
                        // 只发 JPEG 档（编码器兜底）时不会有 VIDEO_CONFIG，这里补上尺寸
                        videoW = jw
                        videoH = jh
                        runOnUiThread(object : Runnable {
                            override fun run() {
                                applyAspect(jw, jh)
                            }
                        })
                    }
                    jpegCount++
                    if (jpegCount % 30 == 0) {
                        Log.i("FYCtl", "JPEG 帧 " + jpegCount + " 张，最近 " + jw + "x" + jh
                                + "，" + (data.size / 1024) + " KB")
                    }
                    jpegExec.execute(object : Runnable {
                        override fun run() {
                            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return
                            runOnUiThread(object : Runnable {
                                override fun run() {
                                    val jv = jpegView ?: return
                                    jv.setImageBitmap(bmp)
                                    jv.visibility = View.VISIBLE
                                    placeholder?.visibility = View.GONE
                                }
                            })
                        }
                    })
                }
                Proto.T_VIDEO_CONFIG -> {
                    val codec = r.i()
                    val w = r.i()
                    val h = r.i()
                    val rot = r.i()
                    val sps = r.bytes()
                    val pps = r.bytes()
                    jpegView?.visibility = View.GONE
                    if (codec != videoCodec) codecFallbackSent = false
                    videoCodec = codec
                    videoW = w
                    videoH = h
                    player.config(codec, sps, pps, w, h, rot)
                    lastFrameAt = 0
                    scheduleKeyframeCheck()
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            applyAspect(w, h)
                        }
                    })
                }
                Proto.T_VIDEO_DATA -> {
                    lastFrameAt = SystemClock.uptimeMillis()
                    val frameIndex = videoFrames
                    videoFrames++
                    if (frameIndex == 0) {
                        runOnUiThread(object : Runnable {
                            override fun run() {
                                placeholder?.visibility = View.GONE
                            }
                        })
                    }
                    val pts = r.l()
                    r.i()
                    val au = r.bytes()
                    player.frame(au, pts)
                }
                Proto.T_STATS -> {
                    val fps = r.i()
                    val kbps = r.i()
                    padFps = fps
                    padKbps = kbps
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            statsText.setText(videoW.toString() + "×" + videoH + " · " + fps + " fps · " + kbps + " kbps")
                        }
                    })
                }
                Proto.T_LOG -> {
                    val msg = r.utf()
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            logText?.text = msg
                        }
                    })
                }
                Proto.T_CLIP_DATA -> {
                    val text = r.utf()
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            clipView?.text = if (text.isEmpty()) "（被控端剪贴板为空）" else text
                        }
                    })
                }
                Proto.T_AUDIO_CONFIG -> {
                    val sr = r.i()
                    val ch = r.i()
                    val asc = r.bytes()
                    audioPlayer?.config(sr, ch, asc)
                }
                Proto.T_AUDIO_DATA -> {
                    val pts = r.l()
                    val frame = r.bytes()
                    audioPlayer?.frame(frame, pts)
                }
                Proto.T_FILE_LIST_RESP -> {
                    val path = r.utf()
                    val n = r.i()
                    val rows = ArrayList<Array<String>>(n)
                    for (i in 0 until n) {
                        val name = r.utf()
                        val size = r.l()
                        val dir = (r.i() and 1) != 0
                        rows.add(arrayOf(name, size.toString(), if (dir) "1" else "0"))
                    }
                    runOnUiThread(object : Runnable {
                        override fun run() {
                            fillFileList(path, rows)
                        }
                    })
                }
                Proto.T_FILE_PULL_BEGIN -> {
                    val name = r.utf()
                    val size = r.l()
                    startPull(name, size)
                }
                Proto.T_FILE_PULL_CHUNK -> {
                    // 裸字节块：长度就是帧长
                    writePullChunk(f.data)
                }
                Proto.T_FILE_PULL_END -> finishPull(true, null)
                Proto.T_FILE_PULL_ERR -> {
                    val msg = r.utf()
                    finishPull(false, msg)
                }
                Proto.T_FILE_RESUME -> {
                    r.utf()
                    r.l()
                    FileSender.onResume(r.l())
                }
                Proto.T_BYE -> throw IOException("被控端结束了会话")
                Proto.T_PONG -> {
                }
                else -> {
                }
            }
        }
    }

    private fun scaleModeLabel(): String = when (scaleMode) {
        1 -> "裁剪填充"
        2 -> "原始像素"
        else -> "适应屏幕"
    }

    private fun applyAspect(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        videoW = w
        videoH = h
        val cw = root.width
        val ch = root.height
        if (cw <= 0 || ch <= 0) {
            root.post(object : Runnable {
                override fun run() {
                    applyAspect(videoW, videoH)
                }
            })
            return
        }
        val scale = when (scaleMode) {
            1 -> Math.max(cw / w.toFloat(), ch / h.toFloat())
            2 -> 1f
            else -> Math.min(cw / w.toFloat(), ch / h.toFloat())
        }
        val vw = Math.max(1, (w * scale).toInt())
        val vh = Math.max(1, (h * scale).toInt())
        surface.layoutParams = FrameLayout.LayoutParams(vw, vh, Gravity.CENTER)
        surface.requestLayout()
        jpegView?.layoutParams = FrameLayout.LayoutParams(vw, vh, Gravity.CENTER)
        jpegView?.requestLayout()
        stageTouch?.setVideoSize(w, h)
    }

    /* ================= 反向拉文件 ================= */

    /** 打开「被控端文件」浏览器（每次都从入口目录开始）。 */
    private fun showFileSheet() {
        val box = Ui.column(this)
        val fpt = Ui.text(this, "位置：/", 11.5f, Ui.TEXT_FAINT)
        filePathText = fpt
        fpt.typeface = Ui.MONO
        box.addView(fpt)
        val flb = Ui.column(this)
        fileListBox = flb
        box.addView(flb)
        val sheet = Ui.sheet(this, "拉取被控端文件", box)
        fileSheet = sheet
        sheet.show()
        browsePath = ""
        requestFileList("")
    }

    private fun requestFileList(path: String?) {
        browsePath = path ?: ""
        val flb = fileListBox
        if (flb != null) {
            flb.removeAllViews()
            flb.addView(Ui.text(this, "加载中…", 13f, Ui.TEXT_DIM))
        }
        val w = Link.W()
        w.utf(browsePath)
        sendAsync(Proto.T_FILE_LIST_REQ, w.toByteArray())
    }

    /** 收到目录列表后重建界面：目录可点进去，文件可点下载。 */
    private fun fillFileList(path: String?, rows: List<Array<String>>) {
        val box = fileListBox ?: return
        box.removeAllViews()
        filePathText?.text = "位置：" + (if (path == null || path.isEmpty()) "/" else path)
        if (browsePath.isNotEmpty() || !path.isNullOrEmpty()) {
            box.addView(Ui.sheetItem(this, "⬆ 返回上级", "回到上一层目录", false,
                View.OnClickListener {
                    val p = browsePath
                    val idx = p.lastIndexOf('/')
                    requestFileList(if (idx <= 0) "" else p.substring(0, idx))
                }))
        }
        if (rows.isEmpty()) {
            box.addView(Ui.text(this, "（这里是空的，或没有权限）", 13f, Ui.TEXT_FAINT))
            return
        }
        val base = browsePath
        for (row in rows) {
            val name = row[0]
            val size = row[1].toLong()
            val dir = "1" == row[2]
            val sub = if (dir) "目录" else sizeText(size)
            box.addView(Ui.sheetItem(this, (if (dir) "📁 " else "📄 ") + name, sub, false,
                View.OnClickListener {
                    if (dir) {
                        val next = if (base.endsWith("/") || base.isEmpty())
                            base + name else base + "/" + name
                        requestFileList(next)
                    } else {
                        val full = if (base.endsWith("/") || base.isEmpty())
                            base + name else base + "/" + name
                        startPullRequest(full)
                        toastOnUi("开始下载 " + name)
                    }
                }))
        }
    }

    private fun sizeText(size: Long): String {
        if (size < 1024) return size.toString() + " B"
        if (size < 1024 * 1024) return (size / 1024).toString() + " KB"
        if (size < 1024L * 1024 * 1024) return (size / 1024 / 1024).toString() + " MB"
        return (size / 1024 / 1024 / 1024).toString() + " GB"
    }

    private fun startPullRequest(fullPath: String) {
        val w = Link.W()
        w.utf(fullPath)
        sendAsync(Proto.T_FILE_PULL_REQ, w.toByteArray())
    }

    /** 被控端确认开始发文件：在控制端本机建文件。 */
    private fun startPull(name: String, size: Long) {
        try {
            val dir = getExternalFilesDir("Download") ?: getFilesDir()
            if (!dir.exists()) dir.mkdirs()
            var out = File(dir, name)
            var i = 1
            while (out.exists()) {
                out = File(dir, "(" + i + ")" + name)
                i++
            }
            pullOut = FileOutputStream(out)
            pullName = name
            pullSize = size
            pullGot = 0
            pullStartedAt = System.currentTimeMillis()
            toastOnUi("正在接收 " + name)
        } catch (t: Throwable) {
            pullOut = null
            toastOnUi("建文件失败: " + t.message)
        }
    }

    private fun writePullChunk(chunk: ByteArray?) {
        val out = pullOut ?: return
        if (chunk == null || chunk.isEmpty()) return
        try {
            out.write(chunk)
            pullGot += chunk.size
        } catch (t: Throwable) {
            try {
                out.close()
            } catch (_: Throwable) {
            }
            pullOut = null
        }
    }

    private fun finishPull(ok: Boolean, err: String?) {
        val out = pullOut
        if (out != null) {
            try {
                out.close()
            } catch (_: Throwable) {
            }
            pullOut = null
        }
        if (!ok) {
            toastOnUi("下载失败: " + err)
            return
        }
        val dt = Math.max(1L, System.currentTimeMillis() - pullStartedAt)
        val speed = (pullGot / 1024).toString() + " KB / " + dt + " ms"
        val name = pullName
        val size = pullGot
        try {
            val dir = getExternalFilesDir("Download")
            val path = if (dir == null) "" else File(dir, name ?: "file").absolutePath
            FileHistory.add(this, name, path, size)
        } catch (_: Throwable) {
        }
        toastOnUi("已保存 " + name + "（" + speed + "）")
        pullName = null
        pullGot = 0
    }
    /* ================= 输入回传 ================= */

    /** 画面触摸统一入口：子控件（工具条/面板）先消费，剩下的归视口手势。 */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (super.dispatchTouchEvent(ev)) return true
        val st = stageTouch
        if (st != null) return st.onTouch(ev)
        return false
    }

    internal fun chromeKey(code: Int) {
        sendKey(code)
    }

    internal fun chromeText(text: String) {
        if (link == null || !connected || text.isEmpty()) return
        val w = Link.W()
        w.utf(text)
        sendAsync(Proto.T_TEXT, w.toByteArray())
    }

    internal fun chromeBackspace(n: Int) {
        for (i in 0 until n) sendKey(67)
    }

    internal fun showIme(v: View) {
        try {
            v.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {
        }
    }

    /** 开始 / 停止录制当前画面（只录视频，不含声音）。 */
    private fun toggleRecording() {
        val rec = recorder
        if (rec != null) {
            try { rec.stop() } catch (_: Exception) { }
            try { rec.release() } catch (_: Exception) { }
            recorder = null
            try { virtualDisplay?.release() } catch (_: Exception) { }
            virtualDisplay = null
            try { recorderProj?.stop() } catch (_: Exception) { }
            recorderProj = null
            // 录屏用的一次性前台服务（媒体投射类型）要一起停掉，否则通知会一直挂着
            try { stopService(Intent(this, HostService::class.java)) } catch (_: Exception) { }
            toastOnUi("已保存：" + (recordFile?.absolutePath ?: "?"))
            return
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_REC)
    }

    private fun handleRecordResult(resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            toastOnUi("已取消录屏")
            return
        }
        try {
            startForegroundService(Intent(this, HostService::class.java).putExtra(HostService.EXTRA_PROJECTION_ONLY, true))
        } catch (_: Exception) { }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        Handler(Looper.getMainLooper()).postDelayed(object : Runnable {
            override fun run() {
                try {
                    startRecordingWithProjection(mpm.getMediaProjection(resultCode, data))
                } catch (e: Exception) {
                    Log.w("FYCtl", "录屏授权失败", e)
                    toastOnUi("录屏授权失败：" + (e.message ?: e.javaClass.simpleName))
                }
            }
        }, 800)
    }

    /** 用 MediaProjection 录本机屏幕（MediaRecorder 不能直接吃 SurfaceView 的 Surface，会报 not a PersistentSurface）。 */
    private fun startRecordingWithProjection(proj: MediaProjection) {
        val metrics = resources.displayMetrics
        var w = metrics.widthPixels
        var h = metrics.heightPixels
        val k = Math.min(1f, Math.min(1080f / w, 1920f / h))
        w = ((w * k).toInt() / 2) * 2
        h = ((h * k).toInt() / 2) * 2
        if (w < 2) w = 720
        if (h < 2) h = 1280
        val dir = externalCacheDir ?: cacheDir
        val f = java.io.File(dir, "vanta_rec_" + System.currentTimeMillis() + ".mp4")
        val r = MediaRecorder()
        try {
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(w, h)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate(8_000_000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            val surf = r.surface
            virtualDisplay = proj.createVirtualDisplay("vanta_rec", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surf, null, null)
            r.start()
            recorderProj = proj
            recorder = r
            recordFile = f
            toastOnUi("开始录屏，再次点「停止录制」保存")
        } catch (e: Exception) {
            try { r.release() } catch (_: Exception) { }
            try { proj.stop() } catch (_: Exception) { }
            Log.w("FYCtl", "录屏启动失败", e)
            toastOnUi("录制失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    internal fun chromeSurface(): SurfaceView = surface

    internal fun chromeJpeg(): ImageView? = jpegView

    internal fun disconnectAll() {
        disconnect()
    }

    internal fun setViewOnly(on: Boolean) {
        viewOnly = on
        stageTouch?.pointerMode = false
        if (on) toastOnUi("观看模式：只收画面，不发送任何输入")
    }

    internal fun isViewOnly(): Boolean = viewOnly

    private fun sendTouch(e: MotionEvent) {
        val l = link
        if (l == null || !connected) return
        val viewW = surface.width
        val viewH = surface.height
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return
        val sx = videoW / viewW.toFloat()
        val sy = videoH / viewH.toFloat()

        val action = e.actionMasked
        val actionIndex = e.actionIndex
        val lifting = action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP

        var n = 0
        for (i in 0 until e.pointerCount) {
            if (lifting && i == actionIndex) continue
            n++
        }
        val w = Link.W()
        w.i(n)
        for (i in 0 until e.pointerCount) {
            if (lifting && i == actionIndex) continue
            var x = e.getX(i) * sx
            var y = e.getY(i) * sy
            if (x < 0) x = 0f
            if (y < 0) y = 0f
            if (x > videoW) x = videoW.toFloat()
            if (y > videoH) y = videoH.toFloat()
            w.i(e.getPointerId(i)).f(x).f(y)
        }
        queueTouch(w.toByteArray())
    }

    /** JPEG 画面是等比居中的，触摸坐标要减去黑边再换算。 */
    private fun sendTouchJpeg(e: MotionEvent) {
        val l = link
        val jv = jpegView
        if (l == null || !connected || jv == null || videoW <= 0 || videoH <= 0) return
        val vw = jv.width
        val vh = jv.height
        if (vw <= 0 || vh <= 0) return
        val sc = Math.min(vw / videoW.toFloat(), vh / videoH.toFloat())
        val dw = videoW * sc
        val dh = videoH * sc
        val ox = (vw - dw) / 2f
        val oy = (vh - dh) / 2f

        val action = e.actionMasked
        val actionIndex = e.actionIndex
        val lifting = action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP
        var n = 0
        for (i in 0 until e.pointerCount) {
            if (lifting && i == actionIndex) continue
            n++
        }
        val w = Link.W()
        w.i(n)
        for (i in 0 until e.pointerCount) {
            if (lifting && i == actionIndex) continue
            var x = (e.getX(i) - ox) / sc
            var y = (e.getY(i) - oy) / sc
            x = Math.max(0f, Math.min(videoW.toFloat(), x))
            y = Math.max(0f, Math.min(videoH.toFloat(), y))
            w.i(e.getPointerId(i)).f(x).f(y)
        }
        queueTouch(w.toByteArray())
    }

    private fun queueTouch(payload: ByteArray, urgent: Boolean = false) {
        val start: Boolean
        synchronized(touchLock) {
            if (urgent) {
                urgentTouch.add(payload)
            } else {
                pendingTouch = payload
            }
            start = !touchScheduled
            if (start) touchScheduled = true
        }
        if (!start) return
        sendExec.execute(object : Runnable {
            override fun run() {
                while (true) {
                    val p: ByteArray? = synchronized(touchLock) {
                        val u = if (urgentTouch.isNotEmpty()) urgentTouch.removeFirst() else null
                        val cur = u ?: pendingTouch
                        if (u == null) pendingTouch = null
                        if (cur == null) touchScheduled = false
                        cur
                    }
                    if (p == null) return
                    val l = link
                    if (l == null || !connected) {
                        synchronized(touchLock) {
                            touchScheduled = false
                        }
                        return
                    }
                    try {
                        l.send(Proto.T_TOUCH, p)
                    } catch (ex: IOException) {
                        synchronized(touchLock) {
                            touchScheduled = false
                        }
                        return
                    }
                }
            }
        })
    }

    private fun sendAsync(type: Int, payload: ByteArray) {
        sendExec.execute(object : Runnable {
            override fun run() {
                val l = link
                if (l == null || !connected) return
                try {
                    l.send(type, payload)
                } catch (ex: IOException) {
                    Log.w("FYCtl", "sendAsync failed: " + ex)
                }
            }
        })
    }

    private fun scheduleKeyframeCheck() {
        configSeq++
        val myConfig = configSeq
        root.postDelayed(object : Runnable {
            override fun run() {
                if (!connected || myConfig != configSeq) return
                val now = SystemClock.uptimeMillis()
                if (lastFrameAt != 0L && now - lastFrameAt < 1500) return
                if (now - lastKeyReq < 1500) return
                lastKeyReq = now
                Log.i("FYCtl", "请求关键帧")
                sendAsync(Proto.T_REQ_KEY, ByteArray(0))
            }
        }, 1200L)
    }

    private fun sendKey(keyCode: Int) {
        if (link == null || !connected) return
        val down = Link.W()
        down.i(keyCode).i(0)
        sendAsync(Proto.T_KEY, down.toByteArray())
        val up = Link.W()
        up.i(keyCode).i(1)
        sendAsync(Proto.T_KEY, up.toByteArray())
    }

    /**
     * 组合键：依次按下 mods、按下并抬起主键、再逆序松开 mods。
     * 走同一个串行队列，保证被控端看到的顺序与桌面一致（Ctrl 先按住再点键）。
     */
    internal fun chromeKeyCombo(mods: IntArray, keyCode: Int) {
        if (link == null || !connected) return
        for (m in mods) {
            val d = Link.W()
            d.i(m).i(0)
            sendAsync(Proto.T_KEY, d.toByteArray())
        }
        sendKey(keyCode)
        for (m in mods.reversed()) {
            val u = Link.W()
            u.i(m).i(1)
            sendAsync(Proto.T_KEY, u.toByteArray())
        }
    }

    /**
     * 二级返回（防误触，固定两次）：
     *   第一次：顺手收起工具条 + 顶部提示「再按一次断开」，会话保持；
     *   第二次（3 秒内）：真正断开并退出。
     * 未连接时（连接面板）直接退出。
     */
    /* ================= 全屏（会话期间隐藏状态栏 / 导航栏） ================= */

    private var immersive = false

    /**
     * 连上被控端后进入沉浸式全屏：隐藏状态栏与导航栏，画面顶到最上面。
     * 用户从边缘下拉/上划仍可临时唤出系统栏（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE）。
     */
    private fun enterImmersive() {
        immersive = true
        val w = getWindow()
        if (w == null) return
        if (Build.VERSION.SDK_INT >= 30) {
            val ic = w.getInsetsController()
            if (ic != null) {
                ic.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)
                ic.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    /** 断开/连接面板出现时恢复系统栏。 */
    private fun exitImmersive() {
        immersive = false
        val w = getWindow()
        if (w == null) return
        if (Build.VERSION.SDK_INT >= 30) {
            val ic = w.getInsetsController()
            if (ic != null) {
                ic.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_VISIBLE or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 从通知栏/最近任务回来、或有弹层抢焦点后，系统栏可能被重新显示：回到会话就再收起来
        if (hasFocus && immersive && connected) {
            enterImmersive()
        }
    }

    override fun onResume() {
        super.onResume()
        if (connected) enterImmersive()
        else exitImmersive()
    }

    override fun onBackPressed() {
        if (!connected) {
            super.onBackPressed()
            return
        }
        if (backTwice.confirm(this, "再按一次返回即断开并退出")) {
            disconnect()
            super.onBackPressed()
            return
        }
        // 第一次返回：收起工具条，让画面露出来
        if (barVisible || topBar?.visibility == View.VISIBLE) {
            setBarVisible(false)
        }
    }

    private fun disconnect() {
        val l = link
        link = null
        connected = false
        audioWanted = false
        exitImmersive()
        audioPlayer?.stop()
        if (l == null) return
        try {
            sendExec.execute(object : Runnable {
                override fun run() {
                    try {
                        val w = Link.W()
                        w.i(0)
                        l.send(Proto.T_TOUCH, w.toByteArray())
                    } catch (_: Throwable) {
                    }
                    try {
                        l.send(Proto.T_BYE, ByteArray(0))
                    } catch (_: Throwable) {
                    }
                    l.close()
                }
            })
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        try {
            stopMic()
        } catch (_: Throwable) {
        }
        disconnect()
        try {
            sendExec.shutdown()
            sendExec.awaitTermination(300L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        }
        if (this::player.isInitialized) player.stop()
        super.onDestroy()
    }

    private companion object {
        private const val KEYCODE_BACK = 4
        private const val KEYCODE_HOME = 3
        private const val KEYCODE_APP_SWITCH = 187
        private const val REQ_PICK_FILE = 1001

        /** 画质档位：{标签, 副标题, 码率, 分频} */
        private val QUALITY_PRESETS = arrayOf(
            arrayOf("流畅", "2 Mbps · 原始分辨率", "2000000", "1"),
            arrayOf("标准", "4 Mbps · 原始分辨率", "4000000", "1"),
            arrayOf("高清", "8 Mbps · 原始分辨率（默认）", "8000000", "1"),
            arrayOf("极高", "16 Mbps · 原始分辨率", "16000000", "1"),
            arrayOf("省流", "3 Mbps · 半分辨率", "3000000", "2"),
            arrayOf("极省流", "2 Mbps · 1/3 分辨率", "2000000", "3")
        )
    }
}
