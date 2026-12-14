package com.vanta.remote.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

import com.vanta.remote.host.HostCore
import com.vanta.remote.host.PlaybackAudio
import com.vanta.remote.host.HostService
import com.vanta.remote.host.RelayHost
import com.vanta.remote.host.RootShell
import com.vanta.remote.net.AccountClient
import com.vanta.remote.net.Proto
import com.vanta.remote.util.AccountStore
import com.vanta.remote.util.FileHistory
import com.vanta.remote.util.History
import com.vanta.remote.util.Util

import java.util.Locale

/** 被控端界面：PIN / 设备码 / 传输方式 / 运行日志。 */
class HostActivity : Activity() {

    /** 退出时淡出，和 Flutter 外壳的淡入接上，避免整屏硬切。 */
    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private lateinit var stateText: TextView
    private lateinit var pinText: TextView
    private lateinit var addrText: TextView
    private lateinit var logText: TextView
    private lateinit var toggle: TextView
    private lateinit var stateDot: View
    private lateinit var seg: LinearLayout

    private lateinit var lanBox: LinearLayout
    private lateinit var relayBox: LinearLayout
    private lateinit var portEdit: EditText
    private lateinit var pinEdit: EditText
    private lateinit var pinTag: TextView
    private var ttlText: TextView? = null
    private var ttlMin = 0

    private lateinit var relayHostEdit: EditText
    private lateinit var relayPortEdit: EditText
    private lateinit var deviceEdit: EditText
    private lateinit var oneTimeCheck: CheckBox
    private lateinit var hevcCheck: CheckBox
    private var audioEnabled = true
    private val REQ_PROJECTION = 0x5A11
    private val REQ_MIC = 0x5A12
    private var pinRemain: TextView? = null
    private var modeText: TextView? = null
    private var rootStateText: TextView? = null
    private lateinit var rootRow: LinearLayout
    private lateinit var tlsCheck: CheckBox
    private var fpText: TextView? = null

    private var pin: String? = null
    /** 传输方式：auto（局域网优先，失败走中继）/ lan / relay */
    private var hostMode = "auto"
    private var fileHistBox: LinearLayout? = null
    private var lastFileSig: String? = null
    /** root 是否可用（被控端强制 root：不可用就整页盖住） */
    @Volatile
    private var rootOk = true
    private var rootGateView: View? = null
    private val handler = Handler(Looper.getMainLooper())

    private val refresh: Runnable = object : Runnable {
        override fun run() {
            updateUi()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.initTypefaces(this)
        // 已登录时用账号里的验证码当 PIN：桌面端「我的设备 → 连接桌面」直接拿它以验证码连进来
        val acct0 = AccountStore.load(this)
        val acctPin = if (acct0.token.isNotEmpty()) acct0.verifyCode else ""
        pin = if (acctPin.length == 6) acctPin else Util.randomPin(6)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.setFillViewport(true)
        val root = Ui.column(this)
        scroll.addView(root)
        installRootGate(scroll)

        val pad = Ui.dp(this, 18f)

        /* ---------------- 顶部状态 ---------------- */
        val head = Ui.column(this)
        head.setPadding(pad, Ui.dp(this, 20f), pad, Ui.dp(this, 2f))
        val stateRow = Ui.row(this)
        stateDot = Ui.dot(this, Ui.WARN, 8)
        (stateDot.layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.dp(this, 8f)
        stateRow.addView(stateDot)
        stateText = Ui.text(this, "未启动", 13f, Ui.TEXT)
        stateText.setTypeface(Ui.SANS_MED)
        stateRow.addView(stateText)
        head.addView(stateRow)
        root.addView(head)

        val body = Ui.column(this)
        body.setPadding(pad, Ui.dp(this, 0f), pad, Ui.dp(this, 24f))
        root.addView(body)

        /* ---------------- PIN 卡：大号等宽数字，点按复制 ---------------- */
        val pinCard = Ui.card(this)
        pinCard.setClickable(true)
        pinCard.setFocusable(true)
        pinCard.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                if (HostCore.pinExpired) {
                    renewNow()
                } else {
                    copy(pinText.text.toString(), "PIN 已复制")
                }
            }
        })
        pinCard.addView(Ui.caption(this, "PIN · 点按复制给控制端"))
        pinText = Ui.monoWide(this, "– – – – – –", 40f, Ui.ACCENT, 0.12f)
        pinText.setGravity(Gravity.CENTER)
        pinText.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 4f))
        pinCard.addView(pinText)
        val remain = Ui.text(this, "", 12.5f, Ui.TEXT_DIM)
        pinRemain = remain
        remain.setGravity(Gravity.CENTER)
        pinCard.addView(remain)
        body.addView(pinCard)

        /* ---------------- 信息卡：地址 / 传输方式 / root / 声音 ---------------- */
        val infoCard = Ui.card(this)
        infoCard.addView(Ui.cardTitle(this, "本机信息"))

        val rowAddr = Ui.row(this)
        rowAddr.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        val addrLabel = Ui.caption(this, "地址")
        addrLabel.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rowAddr.addView(addrLabel)
        addrText = Ui.mono(this, "—", 12.5f, Ui.TEXT)
        addrText.setGravity(Gravity.END)
        rowAddr.addView(addrText)
        infoCard.addView(rowAddr)

        val rowMode = Ui.row(this)
        rowMode.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        val modeLabel = Ui.caption(this, "传输方式")
        modeLabel.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rowMode.addView(modeLabel)
        val modeView = Ui.text(this, "局域网直连", 13f, Ui.TEXT)
        modeText = modeView
        modeView.setTypeface(Ui.SANS_MED)
        rowMode.addView(modeView)
        infoCard.addView(rowMode)

        val rowRoot = Ui.row(this)
        rowRoot.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        val rootLabel = Ui.caption(this, "root 权限")
        rootLabel.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rowRoot.addView(rootLabel)
        val rootStateView = Ui.text(this, "检测中…", 13f, Ui.TEXT_DIM)
        rootStateText = rootStateView
        rootStateView.setTypeface(Ui.SANS_MED)
        rootRow = rowRoot
        rowRoot.addView(rootStateView)
        infoCard.addView(rowRoot)

        infoCard.addView(Ui.divider(this))
        infoCard.addView(Ui.switchRow(this, "允许控制端收听本机声音",
                "免 root：捕获系统播放声音，首次需要授权投屏", getPrefs().getBoolean("audio_enabled", true),
                object : Ui.OnSwitchChange {
                    override fun onChanged(on: Boolean) {
                        audioEnabled = on
                        getPrefs().edit().putBoolean("audio_enabled", on).apply()
                        if (on) ensureMicThenProjection()
                    }
                }))
        body.addView(infoCard)
        /* ---------------- PIN 设置卡 ---------------- */
        val status = Ui.card(this)
        status.addView(Ui.cardTitle(this, "PIN 与安全"))

        // ---- 自定义 PIN ----
        status.addView(Ui.divider(this))
        val pinRow = Ui.row(this)
        val pinLabel = Ui.caption(this, "自定义 PIN")
        pinLabel.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pinRow.addView(pinLabel)
        val pinRandom = Ui.text(this, "随机", 12.5f, Ui.ACCENT)
        pinRandom.setPadding(Ui.dp(this, 10f), Ui.dp(this, 4f), Ui.dp(this, 2f), Ui.dp(this, 4f))
        pinRandom.setClickable(true)
        pinRandom.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                pinEdit.setText("")
                pin = Util.randomPin(6)
                getPrefs().edit().remove("custom_pin").apply()
                updateUi()
                toast("已改为每次启动随机生成")
            }
        })
        pinRow.addView(pinRandom)
        status.addView(pinRow)

        pinEdit = Ui.input(this, "留空 = 每次启动随机生成")
        pinEdit.setInputType(InputType.TYPE_CLASS_NUMBER)
        pinEdit.setFilters(arrayOf<InputFilter>(InputFilter.LengthFilter(8)))
        pinEdit.setText(getPrefs().getString("custom_pin", ""))
        pinEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }

            override fun afterTextChanged(s: Editable?) {
                // 输入即保存，避免用户填了 PIN 却没点启动导致没记住
                val v = if (s == null) "" else s.toString().trim()
                if (v.length == 0) {
                    getPrefs().edit().remove("custom_pin").apply()
                } else {
                    getPrefs().edit().putString("custom_pin", v).apply()
                }
                if (!HostCore.running) updateUi()
            }
        })
        val pelp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        pelp.topMargin = Ui.dp(this, 10f)
        pinEdit.setLayoutParams(pelp)
        status.addView(pinEdit)

        pinTag = Ui.text(this, "", 11f, Ui.TEXT_FAINT)
        pinTag.setPadding(0, Ui.dp(this, 6f), 0, 0)
        status.addView(pinTag)

        // ---- PIN 有效期 ----
        val ttlRow = Ui.row(this)
        ttlRow.setPadding(0, Ui.dp(this, 10f), 0, 0)
        ttlRow.setClickable(true)
        ttlRow.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                showTtlSheet()
            }
        })
        val ttlLabel = Ui.caption(this, "PIN 有效期")
        ttlLabel.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        ttlRow.addView(ttlLabel)
        val ttlView = Ui.text(this, "", 12.5f, Ui.ACCENT)
        ttlText = ttlView
        ttlRow.addView(ttlView)
        val ttlArrow = Ui.text(this, " ›", 14f, Ui.TEXT_FAINT)
        ttlRow.addView(ttlArrow)
        status.addView(ttlRow)

        body.addView(status)

        /* ---------------- 传输方式 ---------------- */
        val modeCard = Ui.card(this)
        modeCard.addView(Ui.cardTitle(this, "传输方式"))
        seg = Ui.segmented(this, arrayOf("自动", "局域网直连", "公网中继"), 0,
                object : Ui.OnSegmentChanged {
                    override fun onChanged(index: Int) {
                        setHostMode(if (index == 1) "lan" else if (index == 2) "relay" else "auto")
                    }
                })
        val segLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        segLp.topMargin = Ui.dp(this, 14f)
        seg.setLayoutParams(segLp)
        modeCard.addView(seg)

        val modeHint = Ui.text(this,
                "自动：控制端先探测局域网，连得上就直连，连不上自动走中继（推荐）",
                10.5f, Ui.TEXT_FAINT)
        modeHint.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        modeHint.setPadding(0, Ui.dp(this, 10f), 0, 0)
        modeCard.addView(modeHint)

        // 局域网参数
        lanBox = Ui.column(this)
        lanBox.setPadding(0, Ui.dp(this, 16f), 0, 0)
        lanBox.addView(Ui.caption(this, "监听端口"))
        portEdit = Ui.input(this, "8899")
        portEdit.setText(getPrefs().getInt("port", HostCore.DEFAULT_PORT).toString())
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER)
        lanBox.addView(portEdit)
        modeCard.addView(lanBox)

        // 中继参数
        relayBox = Ui.column(this)
        relayBox.setPadding(0, Ui.dp(this, 16f), 0, 0)
        relayBox.addView(Ui.caption(this, "中继地址（默认与账号服务同一台机器）"))
        relayHostEdit = Ui.input(this, "relay.example.com")
        val savedRelay = (getPrefs().getString("relay_host", "") ?: "").trim()
        relayHostEdit.setText(if (savedRelay.isEmpty())
            AccountClient.relayHostOf(AccountClient.API_BASE) else savedRelay)
        relayBox.addView(relayHostEdit)

        relayBox.addView(Ui.caption(this, "中继端口"))
        relayPortEdit = Ui.input(this, "9000")
        relayPortEdit.setText(getPrefs().getInt("relay_port", 9000).toString())
        relayPortEdit.setInputType(InputType.TYPE_CLASS_NUMBER)
        relayBox.addView(relayPortEdit)

        relayBox.addView(Ui.caption(this, "设备码（控制端填同样的码）"))
        deviceEdit = Ui.input(this, "6 位数字")
        // 已登录时默认用账号里的设备 ID 当设备码：桌面端「我的设备 → 连接桌面」直接就能连上
        val acct = AccountStore.load(this)
        val acctLoggedIn = acct.token.isNotEmpty()
        // 登录状态下设备码固定为账号设备 ID（桌面端「我的设备」才能直接连）；未登录才用本地随机码
        var defCode: String? = if (acctLoggedIn)
            AccountStore.ensureDeviceId(this)
        else
            getPrefs().getString("device_code", Util.randomPin(6))
        if (defCode == null || defCode.trim().length == 0) {
            defCode = Util.randomPin(6)
        }
        deviceEdit.setText(defCode)
        deviceEdit.setInputType(InputType.TYPE_CLASS_TEXT)
        relayBox.addView(deviceEdit)

        oneTimeCheck = CheckBox(this)
        oneTimeCheck.setText("一次性设备码（连接成功一次就自动换新码）")
        oneTimeCheck.setTextColor(Ui.TEXT)
        oneTimeCheck.setTextSize(13f)
        oneTimeCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT))
        oneTimeCheck.setChecked(getPrefs().getBoolean("one_time_code", false))
        oneTimeCheck.setPadding(0, Ui.dp(this, 4f), 0, 0)
        relayBox.addView(oneTimeCheck)
        val otHint = Ui.text(this, "开着更安全：用过的码失效，控制端每次要重新看屏上的新码", 10.5f, Ui.TEXT_FAINT)
        otHint.setPadding(Ui.dp(this, 4f), 0, 0, Ui.dp(this, 4f))
        relayBox.addView(otHint)

        tlsCheck = CheckBox(this)
        tlsCheck.setText("使用 TLS 加密（建议开启）")
        tlsCheck.setTextColor(Ui.TEXT)
        tlsCheck.setTextSize(13f)
        tlsCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT))
        tlsCheck.setChecked(getPrefs().getBoolean("relay_tls", true))
        tlsCheck.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        relayBox.addView(tlsCheck)

        val fpView = Ui.text(this, "", 10.5f, Ui.TEXT_FAINT)
        fpText = fpView
        fpView.setTypeface(Ui.MONO)
        fpView.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        relayBox.addView(fpView)

        val clearFp = Ui.secondaryButton(this, "清除已记住的中继证书指纹", object : View.OnClickListener {
            override fun onClick(v: View) {
                RelayHost.clearFingerprint(this@HostActivity)
                updateFp()
            }
        })
        relayBox.addView(clearFp)
        modeCard.addView(relayBox)
        body.addView(modeCard)

        /* ---------------- 画面与声音 ---------------- */
        val avCard = Ui.card(this)
        avCard.addView(Ui.caption(this, "画面"))

        hevcCheck = CheckBox(this)
        hevcCheck.setText("H.265 编码（更省带宽，需要 root）")
        hevcCheck.setTextColor(Ui.TEXT)
        hevcCheck.setTextSize(13f)
        hevcCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT))
        hevcCheck.setChecked(getPrefs().getBoolean("use_hevc", false))
        hevcCheck.setPadding(0, Ui.dp(this, 2f), 0, 0)
        avCard.addView(hevcCheck)
        val hevcHint = Ui.text(this,
                "H.265 走根代理的虚拟屏采集；没有 H.265 编码器的机型会自动回退 H.264",
                10.5f, Ui.TEXT_FAINT)
        hevcHint.setPadding(Ui.dp(this, 4f), 0, 0, Ui.dp(this, 6f))
        avCard.addView(hevcHint)




        body.addView(avCard)

        /* ---------------- 主按钮 ---------------- */
        toggle = Ui.primaryButton(this, "启动被控服务", object : View.OnClickListener {
            override fun onClick(v: View) {
                if (HostCore.running) {
                    stopHost()
                } else {
                    startHost()
                }
            }
        })


        /* ---------------- 日志 ---------------- */
        val logCard = Ui.card(this)
        logCard.addView(Ui.cardTitle(this, "运行日志"))
        val logPanel = Ui.mono(this, "", 10.5f, Ui.TEXT_DIM)
        logText = logPanel
        logPanel.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        logPanel.setBackground(Ui.solid(0xFF0A0E13.toInt(), 14f, this))
        logPanel.setPadding(Ui.dp(this, 12f), Ui.dp(this, 12f), Ui.dp(this, 12f), Ui.dp(this, 12f))
        val llp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 150f))
        llp.topMargin = Ui.dp(this, 14f)
        logPanel.setLayoutParams(llp)
        logPanel.setVerticalScrollBarEnabled(true)
        logCard.addView(logPanel)
        body.addView(logCard)

        /* ---------------- 最近接收的文件 ---------------- */
        val fileCard = Ui.card(this)
        val fileHead = Ui.row(this)
        fileHead.addView(Ui.cardTitle(this, "最近接收的文件"))
        val clearWrap = Ui.row(this)
        clearWrap.setGravity(Gravity.END)
        clearWrap.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val clearBtn = Ui.text(this, "清空", 12.5f, Ui.TEXT_DIM)
        clearBtn.setPadding(Ui.dp(this, 8f), Ui.dp(this, 4f), Ui.dp(this, 4f), Ui.dp(this, 4f))
        clearBtn.setClickable(true)
        clearBtn.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                FileHistory.clear(this@HostActivity)
                lastFileSig = null
                refreshFileHistory()
            }
        })
        clearWrap.addView(clearBtn)
        fileHead.addView(clearWrap)
        fileCard.addView(fileHead)
        val histBox = Ui.column(this)
        fileHistBox = histBox
        histBox.setPadding(0, Ui.dp(this, 6f), 0, 0)
        fileCard.addView(histBox)
        body.addView(fileCard)

        val tips = Ui.text(this,
                "首次启动会弹 root 授权，请选择「允许」并勾选记住。\n"
                        + "服务运行期间可锁屏/切后台，通知栏常驻显示是否正在被控制。",
                11.5f, Ui.TEXT_FAINT)
        tips.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        body.addView(tips)

        val tl = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52f))
        tl.topMargin = Ui.dp(this, 10f)
        toggle.setLayoutParams(tl)
        body.addView(toggle)

        ttlMin = getPrefs().getInt("pin_ttl_min", 0)
        // 服务运行中时以服务的实际设置为准，不要被本地偏好覆盖
        if (!HostCore.running) HostCore.pinTtlMin = ttlMin
        // 一次性迁移：老版本只存了 lan / relay，且 relay_host 可能是空串，
        // 光改 getString 的默认值对老用户无效，所以用 host_mode_ver 强制切到「自动」一次。
        val prefs0 = getPrefs()
        if (prefs0.getInt("host_mode_ver", 0) < 1) {
            prefs0.edit()
                    .putString("host_mode", "auto")
                    .putInt("host_mode_ver", 1)
                    .apply()
        }
        hostMode = prefs0.getString("host_mode", "auto") ?: "auto"
        if (hostMode != "auto" && hostMode != "lan" && hostMode != "relay") hostMode = "auto"
        setHostMode(hostMode)
    }

    private fun getPrefs(): SharedPreferences =
            getSharedPreferences("fy", Context.MODE_PRIVATE)

    private fun setHostMode(m: String) {
        hostMode = m
        Ui.setSegmentSelected(seg, if (m == "auto") 0 else if (m == "lan") 1 else 2)
        lanBox.setVisibility(if (m == "relay") View.GONE else View.VISIBLE)
        relayBox.setVisibility(if (m == "lan") View.GONE else View.VISIBLE)
        getPrefs().edit().putString("host_mode", m).apply()
        updateFp()
        updateUi()
    }

    private fun updateFp() {
        val t = fpText ?: return
        val fp = RelayHost.fingerprint(this)
        if (fp == null) {
            t.setText("尚未记录中继证书指纹（首次连接自动记住）")
        } else {
            t.setText("证书指纹\n" + fp)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    private fun startHost() {
        if (!rootOk) {
            toast("未获得 root 权限，被控端无法启动")
            recheckRoot()
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
            } catch (ignored: Throwable) {
            }
        }
        HostCore.clearLogs()
        val custom = pinEdit.text.toString().trim()
        if (custom.length > 0) {
            if (custom.length < 4 || custom.length > 8 || !custom.matches(Regex("[0-9]+"))) {
                toast("自定义 PIN 需为 4-8 位数字")
                return
            }
            getPrefs().edit().putString("custom_pin", custom).apply()
            pin = custom
        } else {
            getPrefs().edit().remove("custom_pin").apply()
            if (pin.isNullOrEmpty()) {
                val acct2 = AccountStore.load(this)
                if (acct2.token.isNotEmpty() && acct2.verifyCode.length == 6) {
                    pin = acct2.verifyCode
                } else {
                    pin = Util.randomPin(6)
                }
            }
        }
        val port = parsePort(portEdit, HostCore.DEFAULT_PORT)
        val relayPort = parsePort(relayPortEdit, 9000)
        var relayHost = relayHostEdit.text.toString().trim()
        if (relayHost.isEmpty()) relayHost = AccountClient.relayHostOf(AccountClient.API_BASE)
        val device = deviceEdit.text.toString().trim()
        val tls = tlsCheck.isChecked
        val oneTime = oneTimeCheck.isChecked
        val useHevc = hevcCheck.isChecked
        val audioEnabled = this.audioEnabled

        getPrefs().edit()
                .putInt("port", port)
                .putString("relay_host", relayHost)
                .putInt("relay_port", relayPort)
                .putString("device_code", device)
                .putBoolean("relay_tls", tls)
                .putBoolean("one_time_code", oneTime)
                .putBoolean("use_hevc", useHevc)
                .putBoolean("audio_enabled", audioEnabled)
                .putString("host_mode", hostMode)
                .apply()

        if (hostMode == "relay" && (relayHost.length == 0 || device.length == 0)) {
            Toast.makeText(this, "请填写中继地址与设备码", Toast.LENGTH_SHORT).show()
            return
        }

        val i = Intent(this, HostService::class.java)
        i.setAction(HostService.ACTION_START)
        i.putExtra(HostService.EXTRA_PIN, effectivePin())
        i.putExtra(HostService.EXTRA_PORT, port)
        i.putExtra(HostService.EXTRA_MODE, hostMode)
        i.putExtra(HostService.EXTRA_RELAY_HOST, relayHost)
        i.putExtra(HostService.EXTRA_RELAY_PORT, relayPort)
        i.putExtra(HostService.EXTRA_DEVICE, device)
        i.putExtra(HostService.EXTRA_TLS, tls)
        i.putExtra(HostService.EXTRA_TTL_MIN, ttlMin)
        i.putExtra(HostService.EXTRA_ONETIME, oneTime)
        i.putExtra(HostService.EXTRA_CODEC, if (useHevc) Proto.CODEC_HEVC
                else Proto.CODEC_AVC)
        i.putExtra(HostService.EXTRA_AUDIO, audioEnabled)
        HostCore.deviceCode = device
        HostCore.oneTimeCode = oneTime
        HostCore.codec = if (useHevc) Proto.CODEC_HEVC
        else Proto.CODEC_AVC
        HostCore.audioEnabled = audioEnabled
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
    }

    /** 当前会使用的 PIN：填了自定义就用它，否则用本次启动随机生成的。 */
    private fun effectivePin(): String? {
        val custom = pinEdit.text.toString().trim()
        if (custom.length > 0) return custom
        return pin
    }

    /** 有效期选择弹层。 */
    private fun showTtlSheet() {
        val box = Ui.column(this)
        val holder = arrayOfNulls<Dialog>(1)
        for (preset in TTL_PRESETS) {
            val min = Integer.parseInt(preset[1])
            val checked = min == ttlMin
            box.addView(Ui.sheetItem(this, (if (checked) "✓ " else "") + preset[0],
                    if (min == 0) "PIN 一直有效，直到你手动停止服务"
                    else "从启动服务算起，到时自动失效", checked,
                    object : View.OnClickListener {
                        override fun onClick(v: View) {
                            ttlMin = min
                            HostCore.pinTtlMin = min
                            getPrefs().edit().putInt("pin_ttl_min", min).apply()
                            holder[0]?.dismiss()
                            if (HostCore.running) {
                                toast("已保存，重启被控服务后按新有效期生效")
                            }
                            updateUi()
                        }
                    }))
        }
        val d = Ui.sheet(this, "PIN 有效期", box)
        holder[0] = d
        d.show()
    }

    /** 过期后手动重新生效（自定义 PIN 走这条）。 */
    private fun renewNow() {
        val i = Intent(this, HostService::class.java)
        i.setAction(HostService.ACTION_START)
        i.putExtra(HostService.EXTRA_RENEW, true)
        i.putExtra(HostService.EXTRA_PIN, effectivePin())
        i.putExtra(HostService.EXTRA_PORT, parsePort(portEdit, HostCore.DEFAULT_PORT))
        i.putExtra(HostService.EXTRA_MODE, hostMode)
        i.putExtra(HostService.EXTRA_RELAY_HOST, relayHostEdit.text.toString().trim())
        i.putExtra(HostService.EXTRA_RELAY_PORT, parsePort(relayPortEdit, 9000))
        i.putExtra(HostService.EXTRA_DEVICE, deviceEdit.text.toString().trim())
        i.putExtra(HostService.EXTRA_TLS, tlsCheck.isChecked)
        i.putExtra(HostService.EXTRA_TTL_MIN, ttlMin)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
        toast("PIN 已重新生效")
        handler.postDelayed(refresh, 300L)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun parsePort(e: EditText, def: Int): Int {
        return try {
            val v = Integer.parseInt(e.text.toString().trim())
            if (v > 0 && v < 65536) v else def
        } catch (t: Throwable) {
            def
        }
    }

    private fun stopHost() {
        val i = Intent(this, HostService::class.java)
        i.setAction(HostService.ACTION_STOP)
        startService(i)
        HostService.stopCurrent()
    }

    private fun copy(text: String, toast: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("vanta", text))
            Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
        } catch (ignored: Throwable) {
        }
    }

    /* ================= 强制 root 门禁 ================= */

    /** 被控端所有能力都要 root；没 root 就把整页盖住，只留「重新检测 / 返回」。 */
    private fun installRootGate(content: ScrollView) {
        val shellView = FrameLayout(this)
        shellView.setBackgroundColor(Ui.BG)
        shellView.addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val gate = buildRootGate()
        rootGateView = gate
        gate.setVisibility(View.GONE)
        shellView.addView(gate, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(shellView)
        recheckRoot()
    }

    private fun buildRootGate(): View {
        Ui.initTypefaces(this)
        val box = Ui.column(this)
        box.setBackgroundColor(Ui.BG)
        box.setGravity(Gravity.CENTER)
        val p = Ui.dp(this, 26f)
        box.setPadding(p, p, p, p)

        val k = Ui.kicker(this, "VANTA · 被控端")
        k.setGravity(Gravity.CENTER)
        box.addView(k)

        val title = Ui.text(this, "需要 root 权限", 26f, Ui.TEXT)
        title.setTypeface(Ui.SANS_MED)
        title.setGravity(Gravity.CENTER)
        title.setPadding(0, Ui.dp(this, 8f), 0, 0)
        box.addView(title)

        val desc = Ui.text(this,
                "这台手机没拿到 root，被控端用不了。\n"
                        + "抓屏编码、触摸注入、虚拟屏（H.265）、系统声音、读取本机文件，全都依赖 root。\n\n"
                        + "请在被控手机上允许 VANTA 的 root 请求（KernelSU / Magisk 弹窗点「允许」），"
                        + "然后点下面的按钮重新检测。",
                13f, Ui.TEXT_DIM)
        desc.setGravity(Gravity.CENTER)
        desc.setLineSpacing(Ui.dp(this, 5f).toFloat(), 1f)
        desc.setPadding(0, Ui.dp(this, 14f), 0, Ui.dp(this, 8f))
        box.addView(desc)

        val retry = Ui.primaryButton(this, "重新检测 root", object : View.OnClickListener {
            override fun onClick(v: View) {
                recheckRoot()
            }
        })
        val rlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = Ui.dp(this, 18f)
        box.addView(retry, rlp)

        val back = Ui.secondaryButton(this, "返回首页", object : View.OnClickListener {
            override fun onClick(v: View) {
                finish()
            }
        })
        val blp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        blp.topMargin = Ui.dp(this, 10f)
        box.addView(back, blp)

        return box
    }

    /** 重新检测 root：可用就收起门禁，不可用就继续保持盖住。 */
    private fun recheckRoot() {
        Thread(object : Runnable {
            override fun run() {
                val ok = RootShell.available()
                runOnUiThread(object : Runnable {
                    override fun run() {
                        if (isFinishing) return
                        rootOk = ok
                        val gate = rootGateView
                        if (gate != null) {
                            gate.setVisibility(if (ok) View.GONE else View.VISIBLE)
                        }
                    }
                })
            }
        }, "fy-host-root").start()
    }

    private fun updateUi() {
        val running = HostCore.running
        val dotColor: Int
        val state: String
        if (running && HostCore.clientConnected) {
            state = "正在被控制"
            dotColor = Ui.OK
        } else if (running) {
            state = when (hostMode) {
                "lan" -> "运行中 · 等待连接"
                "relay" -> "已登记中继 · 等待接入"
                else -> "运行中 · 局域网 + 中继都在等"
            }
            dotColor = Ui.ACCENT
        } else {
            state = "未启动"
            dotColor = Ui.WARN
        }
        stateText.setText(state)
        stateDot.setBackground(circle(dotColor))
        // 底部主按钮：未启动=蓝色实心启动；运行中=红色描边停止（设计稿）
        if (running) {
            toggle.setText("停止被控服务")
            toggle.setTextColor(Ui.ERR)
            toggle.setBackground(Ui.dangerButtonBackground(this))
        } else {
            toggle.setText("启动被控服务")
            toggle.setTextColor(Ui.ACCENT_FG)
            toggle.setBackground(Ui.primaryButtonBackground(this))
        }
        val shownPin = if (running && HostCore.pin.length > 0) HostCore.pin else effectivePin()
        pinText.setText(shownPin)
        // PIN 下方：剩余时间
        val pr = pinRemain
        if (pr != null) {
            val eff = if (HostCore.running && HostCore.pinTtlMin >= 0) HostCore.pinTtlMin else ttlMin
            if (HostCore.pinExpired) {
                pr.setText("PIN 已过期 · 点按 PIN 重新生效")
                pr.setTextColor(Ui.ERR)
            } else if (eff <= 0) {
                pr.setText("无有效期限制")
                pr.setTextColor(Ui.TEXT_FAINT)
            } else if (HostCore.running && HostCore.pinExpiresAt > 0) {
                val left = Math.max(0L, HostCore.pinExpiresAt - System.currentTimeMillis())
                pr.setText(String.format(Locale.US, "剩余 %d:%02d · 到时自动更换新 PIN",
                        left / 60000, (left % 60000) / 1000))
                pr.setTextColor(if (left < 60000) Ui.WARN else Ui.TEXT_DIM)
            } else {
                pr.setText(eff.toString() + " 分钟后过期（启动后生效）")
                pr.setTextColor(Ui.TEXT_FAINT)
            }
        }
        val effTtl = if (HostCore.running && HostCore.pinTtlMin >= 0) HostCore.pinTtlMin else ttlMin
        val tt = ttlText
        if (tt != null) {
            if (HostCore.pinExpired) {
                tt.setText("已过期 · 点按 PIN 重新生效")
                tt.setTextColor(Ui.ERR)
            } else if (effTtl <= 0) {
                tt.setText("永久")
                tt.setTextColor(Ui.TEXT_DIM)
            } else if (HostCore.running && HostCore.pinExpiresAt > 0) {
                var left = HostCore.pinExpiresAt - System.currentTimeMillis()
                if (left < 0) left = 0L
                val m = left / 60000
                val sec = (left % 60000) / 1000
                tt.setText(String.format(Locale.US, "剩余 %d:%02d", m, sec))
                tt.setTextColor(if (left < 60000) Ui.WARN else Ui.ACCENT)
            } else {
                tt.setText(effTtl.toString() + " 分钟（启动后生效）")
                tt.setTextColor(Ui.TEXT_DIM)
            }
        }
        if (HostCore.pinExpired) {
            pinText.setTextColor(Ui.ERR)
        } else {
            pinText.setTextColor(Ui.ACCENT)
        }

        val custom = pinEdit.text.toString().trim()
        if (custom.length > 0) {
            pinTag.setText("来源：自定义 PIN（固定不变）· 改回「随机」更安全")
            pinTag.setTextColor(Ui.WARN)
        } else {
            pinTag.setText("来源：每次启动随机生成（更安全）")
            pinTag.setTextColor(Ui.TEXT_FAINT)
        }

        val ips = Util.localIps()
        val ip = if (ips.isEmpty()) "未连接 Wi-Fi" else ips[0]
        val lanAddr = ip + ":" + (if (running) HostCore.port
                else parsePort(portEdit, HostCore.DEFAULT_PORT))
        if (hostMode == "lan") {
            addrText.setText(lanAddr)
        } else {
            if (running && HostCore.deviceCode.length > 0 && !deviceEdit.hasFocus()) {
                deviceEdit.setText(HostCore.deviceCode)
            }
            val code = if (running) HostCore.deviceCode else deviceEdit.text.toString()
            addrText.setText(if (hostMode == "relay") code else lanAddr + "  ·  设备码 " + code)
        }
        val mt = modeText
        if (mt != null) {
            mt.setText(
                    if (hostMode == "lan") "局域网直连"
                    else if (hostMode == "relay")
                        ("公网中继" + (if (tlsCheck.isChecked) " · TLS" else " · 明文"))
                    else "自动 · 局域网优先，失败走中继")
        }
        val rst = rootStateText
        if (rst != null) {
            rst.setText(if (rootOk) "已获得" else "未获得")
            rst.setTextColor(if (rootOk) Ui.OK else Ui.ERR)
        }
        logText.setText(HostCore.logText())
        refreshFileHistory()
        updateFp()
    }

    /** 刷新接收文件历史（有变化才重建视图）。 */
    private fun refreshFileHistory() {
        val box = fileHistBox ?: return
        val list = FileHistory.load(this)
        val sig = list.size.toString() + "|" + (if (list.isEmpty()) 0L else list[0].at)
        if (sig == lastFileSig) return
        lastFileSig = sig
        box.removeAllViews()
        if (list.isEmpty()) {
            val empty = Ui.text(this, "还没有收到文件 · 控制端「更多 → 发送文件」可推送", 12.5f, Ui.TEXT_FAINT)
            empty.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 4f))
            box.addView(empty)
            return
        }
        val show = Math.min(4, list.size)
        for (i in 0 until show) {
            val e = list[i]
            val row = Ui.row(this)
            row.setBackground(Ui.ripple(0x22FFFFFF, Ui.solid(0x00000000, 10f, this)))
            row.setPadding(Ui.dp(this, 8f), Ui.dp(this, 9f), Ui.dp(this, 8f), Ui.dp(this, 9f))
            row.setClickable(true)
            row.setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View) {
                    copy(e.path, "已复制文件路径")
                }
            })
            val col = Ui.column(this)
            col.setLayoutParams(LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val t = Ui.text(this, e.name, 13.5f, Ui.TEXT)
            t.setMaxLines(1)
            t.setEllipsize(TextUtils.TruncateAt.MIDDLE)
            col.addView(t)
            val s = Ui.text(this, e.sizeText() + " · 点按复制路径", 10.5f, Ui.TEXT_FAINT)
            s.setPadding(0, Ui.dp(this, 2f), 0, 0)
            col.addView(s)
            row.addView(col)
            val whenLabel = Ui.text(this, History.whenText(e.at), 10.5f, Ui.TEXT_FAINT)
            row.addView(whenLabel)
            val rlp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            rlp.bottomMargin = Ui.dp(this, 2f)
            row.setLayoutParams(rlp)
            box.addView(row)
        }
    }

    private fun circle(color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setShape(GradientDrawable.OVAL)
        d.setColor(color)
        return d
    }

    companion object {
        /** 有效期档位：{标签, 分钟} */
        private val TTL_PRESETS = arrayOf(
                arrayOf("永久（不设置有效期）", "0"),
                arrayOf("5 分钟", "5"),
                arrayOf("30 分钟", "30"),
                arrayOf("1 小时", "60"),
                arrayOf("8 小时", "480"),
                arrayOf("24 小时", "1440"))
    }
    /* ---------------- 投屏授权（免 root 系统声音） ---------------- */

    /** 免 root 声音同时需要录音权限（PlaybackCapture 走 AudioRecord）与投屏授权。 */
    private fun ensureMicThenProjection() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        ensureProjection()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.isNotEmpty()
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ensureProjection()
        } else {
            toastMsg("未授予录音权限，系统声音无法转发")
            audioEnabled = false
        }
    }

    private fun ensureProjection() {
        if (HostCore.projection != null) return
        try {
            val mgr = getSystemService(android.media.projection.MediaProjectionManager::class.java)
            if (mgr == null) {
                toastMsg("本机不支持投屏授权")
                return
            }
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_PROJECTION)
        } catch (t: Throwable) {
            toastMsg("请求投屏授权失败: " + t.message)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            // Android 14+：必须先有 mediaProjection 类型前台服务，getMediaProjection 才不抛 SecurityException
            try {
                val svc = android.content.Intent(this, com.vanta.remote.host.HostService::class.java)
                        .putExtra(com.vanta.remote.host.HostService.EXTRA_PROJECTION_ONLY, true)
                startForegroundService(svc)
            } catch (t: Throwable) {
                HostCore.log("启动前台服务失败: " + t.message)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(Runnable {
            try {
                val mgr = getSystemService(android.media.projection.MediaProjectionManager::class.java)
                val proj = mgr?.getMediaProjection(resultCode, data)
                HostCore.projection = proj
                if (proj != null) {
                    proj.registerCallback(object : android.media.projection.MediaProjection.Callback() {
                        override fun onStop() {
                            HostCore.projection = null
                            HostCore.log("投屏授权已失效")
                        }
                    }, null)
                    HostCore.log("已获得投屏授权，可免 root 转发系统声音")
                } else {
                    toastMsg("获取投屏授权失败")
                }
            } catch (t: Throwable) {
                HostCore.log("获取投屏授权失败: " + t.javaClass.simpleName + ": " + t.message)
                toastMsg("获取投屏授权失败: " + t.message)
            }
            }, 800L)
        } else {
            toastMsg("未授权投屏，系统声音无法转发")
            audioEnabled = false
        }
    }

    private fun toastMsg(msg: String) {
        try {
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}
