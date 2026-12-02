package com.vanta.remote.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

import com.vanta.remote.host.RootShell
import com.vanta.remote.util.AccountStore
import com.vanta.remote.util.History
import com.vanta.remote.util.Util

/**
 * 首页：先选主控还是被控。
 *
 * 按《VANTA 安卓端 UI 设计稿》：
 *   两张大卡片二选一（主控端看别人 / 被控端被别人看，被控端标明需要 root）
 *   最近连接放在下面，点一下回填参数，长按删除
 */
class MainActivity : Activity() {

    private lateinit var ipBox: LinearLayout
    private var historyBox: LinearLayout? = null
    private lateinit var rootText: TextView
    private var acctTitle: TextView? = null
    private var acctSub: TextView? = null
    private lateinit var rootDot: View
    private val backTwice = BackTwice()

    private var rootState = ROOT_UNKNOWN
    private var rootGate: Dialog? = null
    private var rootGateMsg: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.setFillViewport(true)

        val root = Ui.column(this)
        val hpad = Ui.dp(this, 20f)
        root.setPadding(hpad, Ui.dp(this, 22f), hpad, Ui.dp(this, 20f))
        scroll.addView(root, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        /* ---------------- 头部 ---------------- */
        val head = Ui.column(this)
        head.addView(Ui.kicker(this, "VANTA"))
        val title = Ui.hero(this, "远程控制")
        title.setPadding(0, Ui.dp(this, 4f), 0, 0)
        head.addView(title)
        val sub = Ui.text(this, "两台手机装同一个 APK，一台看，一台被看", 12.5f, Ui.TEXT_DIM)
        sub.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 18f))
        head.addView(sub)
        root.addView(head)

        /* ---------------- 账号入口 ---------------- */
        val acctCard = Ui.card(this)
        val acctRow = Ui.row(this)
        acctRow.setClickable(true)
        acctRow.setFocusable(true)
        acctRow.setPadding(0, Ui.dp(this, 2f), 0, Ui.dp(this, 2f))
        acctRow.setOnClickListener {
            startActivity(Intent(this@MainActivity, AccountActivity::class.java))
        }
        val acctDot = Ui.dot(this, Ui.ACCENT, 8)
        val dotLp = acctDot.layoutParams as LinearLayout.LayoutParams
        dotLp.gravity = Gravity.CENTER_VERTICAL
        dotLp.rightMargin = Ui.dp(this, 10f)
        acctRow.addView(acctDot)
        val acctCol = Ui.column(this)
        acctCol.setLayoutParams(LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val acctTitleView = Ui.text(this, "未登录", 14.5f, Ui.TEXT)
        acctTitle = acctTitleView
        acctTitleView.setTypeface(Ui.SANS_MED)
        acctCol.addView(acctTitleView)
        val acctSubView = Ui.text(this, "登录后设备列表跟着账号走", 11.5f, Ui.TEXT_DIM)
        acctSub = acctSubView
        acctSubView.setPadding(0, Ui.dp(this, 3f), 0, 0)
        acctCol.addView(acctSubView)
        acctRow.addView(acctCol)
        val acctGo = Ui.text(this, "管理 ›", 13f, Ui.ACCENT)
        acctGo.setTypeface(Ui.SANS_MED)
        acctGo.setPadding(Ui.dp(this, 8f), 0, 0, 0)
        acctRow.addView(acctGo)
        acctCard.addView(acctRow)
        root.addView(acctCard)
        val acctCardLp = acctCard.layoutParams as LinearLayout.LayoutParams
        acctCardLp.bottomMargin = Ui.dp(this, 12f)

        /* ---------------- 两张大卡片 ---------------- */
        root.addView(Ui.bigCard(this, "主控端", "看另一台手机的屏幕", "免 root", Ui.OK) {
            startActivity(Intent(this@MainActivity, ControllerActivity::class.java))
        })
        root.addView(Ui.bigCard(this, "被控端", "把这台手机的屏幕交给别人看", "需 root", Ui.WARN) {
            requireRootThenEnterHost()
        })

        /* ---------------- 最近连接 ---------------- */
        val historyCard = Ui.card(this)
        val historyHead = Ui.row(this)
        historyHead.addView(Ui.caption(this, "最近连接"))
        val moreWrap = Ui.row(this)
        moreWrap.setGravity(Gravity.END)
        moreWrap.setLayoutParams(LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val moreBtn = Ui.text(this, "全部 ›", 12.5f, Ui.ACCENT)
        moreBtn.setTypeface(Ui.SANS_MED)
        moreBtn.setPadding(Ui.dp(this, 8f), Ui.dp(this, 4f), Ui.dp(this, 4f), Ui.dp(this, 4f))
        moreBtn.setClickable(true)
        moreBtn.setOnClickListener {
            HistorySheet.show(this, object : HistorySheet.Pick {
                override fun onPick(e: History.Entry) {
                    openController(e)
                }
            }, object : Runnable {
                override fun run() {
                    refreshHistory()
                }
            })
        }
        moreWrap.addView(moreBtn)
        historyHead.addView(moreWrap)
        historyCard.addView(historyHead)

        val hb = Ui.column(this)
        hb.setPadding(0, Ui.dp(this, 8f), 0, 0)
        historyBox = hb
        historyCard.addView(hb)
        root.addView(historyCard)

        /* ---------------- 本机状态 ---------------- */
        val info = Ui.card(this)
        info.addView(Ui.cardTitle(this, "本机状态"))

        val rowIp = Ui.row(this)
        rowIp.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        rowIp.addView(Ui.caption(this, "局域网地址"))
        val ib = Ui.row(this)
        ib.setGravity(Gravity.END)
        ib.setLayoutParams(LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rowIp.addView(ib)
        info.addView(rowIp)
        ipBox = ib

        val rowRoot = Ui.row(this)
        rowRoot.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
        rowRoot.addView(Ui.caption(this, "root 权限"))
        val rootRight = Ui.row(this)
        rootRight.setGravity(Gravity.END)
        rootRight.setLayoutParams(LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rootDot = Ui.dot(this, Ui.TEXT_FAINT, 7)
        (rootDot.layoutParams as LinearLayout.LayoutParams).rightMargin = Ui.dp(this, 6f)
        rootRight.addView(rootDot)
        rootText = Ui.text(this, "检测中…", 13f, Ui.TEXT_DIM)
        rootRight.addView(rootText)
        rowRoot.addView(rootRight)
        info.addView(rowRoot)
        root.addView(info)

        val ver = Ui.faint(this, "VANTA v1.9 · 账号体系 / 局域网直连 / TLS 中继")
        ver.setGravity(Gravity.CENTER)
        ver.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 8f))
        root.addView(ver)

        setContentView(scroll)
        checkRootAsync()
    }

    /** 被控端强制 root：没授权就不放行。 */
    private fun requireRootThenEnterHost() {
        if (rootState == ROOT_OK) {
            startActivity(Intent(this, HostActivity::class.java))
            return
        }
        if (rootState == ROOT_CHECKING) {
            toastMsg("正在检测 root…")
            return
        }
        rootState = ROOT_CHECKING
        showRootGate()
        Thread({
            val ok = RootShell.available()
            runOnUiThread {
                if (!isFinishing()) {
                    rootState = if (ok) ROOT_OK else ROOT_DENIED
                    applyRootRow(ok)
                    if (ok) {
                        rootGate?.dismiss()
                        rootGate = null
                        startActivity(Intent(this@MainActivity, HostActivity::class.java))
                    } else {
                        rootGateMsg?.let { msg ->
                            msg.text = "没有拿到 root。请在被控手机上允许 VANTA 的 root 请求" +
                                "（KernelSU / Magisk 里点「允许」），然后点下面的「重新检测」。"
                            msg.setTextColor(Ui.ERR)
                        }
                    }
                }
            }
        }, "fy-gate-root").start()
    }

    private fun applyRootRow(ok: Boolean) {
        rootText.text = if (ok) "已获得" else "未获得"
        rootText.setTextColor(if (ok) Ui.OK else Ui.ERR)
        rootDot.setBackground(dot(if (ok) Ui.OK else Ui.ERR))
    }

    private fun showRootGate() {
        val box = Ui.column(this)
        val msg = Ui.text(this, "正在检测 root 权限…", 13f, Ui.TEXT_DIM)
        rootGateMsg = msg
        msg.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        box.addView(msg)
        val why = Ui.text(this, "被控端要用到：抓屏编码、多点触摸注入、虚拟屏（H.265）、系统声音采集、读取本机文件 —— 这些都必须 root。",
            12.5f, Ui.TEXT_FAINT)
        why.setPadding(0, Ui.dp(this, 12f), 0, 0)
        box.addView(why)

        val retry = Ui.primaryButton(this, "重新检测") {
            rootState = ROOT_UNKNOWN
            rootGateMsg?.let {
                it.text = "正在检测 root 权限…"
                it.setTextColor(Ui.TEXT_DIM)
            }
            requireRootThenEnterHost()
        }
        val rlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f))
        rlp.topMargin = Ui.dp(this, 16f)
        box.addView(retry, rlp)

        val grant = Ui.secondaryButton(this, "去 root 管理器授权") {
            openRootManager()
        }
        val glp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f))
        glp.topMargin = Ui.dp(this, 10f)
        box.addView(grant, glp)

        val gate = Ui.sheet(this, "被控端需要 root", box)
        rootGate = gate
        gate.show()
    }

    private fun openRootManager() {
        val pkgs = arrayOf("me.weishu.kernelsu", "com.topjohnwu.magisk", "com.sauron.kernelsu",
            "com.kingroot.kinguser", "eu.chainfire.supersu")
        for (p in pkgs) {
            try {
                val i = packageManager.getLaunchIntentForPackage(p)
                if (i != null) {
                    startActivity(i)
                    return
                }
            } catch (_: Throwable) {
            }
        }
        toastMsg("没找到 root 管理器，请手动在被控手机上授权")
    }

    private fun toastMsg(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        refreshHistory()
        refreshAccount()
        ipBox.removeAllViews()
        val ips = Util.localIps()
        if (ips.isEmpty()) {
            ipBox.addView(Ui.text(this, "未连接网络", 12.5f, Ui.TEXT_FAINT))
        } else {
            for (i in 0 until Math.min(2, ips.size)) {
                val chip = Ui.mono(this, ips[i], 12f, Ui.ACCENT)
                val lp = Ui.lpWrap()
                lp.leftMargin = if (i == 0) 0 else Ui.dp(this, 6f)
                ipBox.addView(chip, lp)
            }
        }
    }

    /** 首页账号行：显示登录状态与本机设备 / 验证码。 */
    private fun refreshAccount() {
        val titleView = acctTitle ?: return
        val subView = acctSub ?: return
        val s = AccountStore.load(this)
        if (s.loggedIn()) {
            titleView.text = s.displayName()
            val code = s.verifyCode
            if (!code.isNullOrEmpty()) {
                subView.text = "被控验证码 " + code + "（账号设备）"
            } else {
                subView.text = "已登录 · 设备 " + (s.deviceId ?: "")
            }
        } else {
            titleView.text = "未登录"
            subView.text = "登录后设备列表跟着账号走"
        }
    }

    /** 刷新「最近连接」列表（最多展示 3 条）。 */
    private fun refreshHistory() {
        val box = historyBox ?: return
        box.removeAllViews()
        val list = History.load(this)
        if (list.isEmpty()) {
            val empty = Ui.text(this, "还没有记录 · 成功连接一次就会出现在这里", 12.5f, Ui.TEXT_FAINT)
            empty.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
            box.addView(empty)
            return
        }
        val show = Math.min(3, list.size)
        for (i in 0 until show) {
            val e = list[i]
            val row = Ui.row(this)
            row.setBackground(Ui.rowBackground(this))
            row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 12f), Ui.dp(this, 14f), Ui.dp(this, 12f))
            row.setClickable(true)
            row.setFocusable(true)
            row.setOnClickListener {
                openController(e)
            }
            // 长按删除单条
            row.setOnLongClickListener {
                History.remove(this@MainActivity, e.key())
                refreshHistory()
                toastMsg("已删除这条记录")
                true
            }
            val rlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            rlp.bottomMargin = Ui.dp(this, 8f)
            row.setLayoutParams(rlp)

            val col = Ui.column(this)
            col.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val t = Ui.text(this, e.title(), 14f, Ui.TEXT)
            t.setTypeface(Ui.SANS_MED)
            col.addView(t)
            val s = Ui.text(this, e.subtitle(), 11.5f, Ui.TEXT_DIM)
            s.setPadding(0, Ui.dp(this, 3f), 0, 0)
            col.addView(s)
            row.addView(col)

            val arrow = Ui.text(this, "›", 18f, Ui.TEXT_FAINT)
            arrow.setPadding(Ui.dp(this, 8f), 0, 0, 0)
            row.addView(arrow)
            box.addView(row)
        }
        if (list.size > 3) {
            val more = Ui.text(this, "还有 " + (list.size - 3) + " 条记录", 11.5f, Ui.TEXT_FAINT)
            more.setPadding(Ui.dp(this, 14f), Ui.dp(this, 6f), 0, 0)
            box.addView(more)
        }
    }

    /** 打开控制端并预填历史参数（不自动连接，PIN 可能已经变了）。 */
    private fun openController(e: History.Entry) {
        val i = Intent(this, ControllerActivity::class.java)
        i.putExtra("prefill", true)
        i.putExtra("pin", e.pin ?: "")
        if (History.MODE_RELAY == e.mode) {
            i.putExtra("relay_host", e.host)
            i.putExtra("relay_port", e.port)
            i.putExtra("device_code", e.deviceCode)
            i.putExtra("relay_tls", e.tls)
        } else {
            i.putExtra("ip", e.host)
            i.putExtra("port", e.port)
        }
        startActivity(i)
    }

    override fun onBackPressed() {
        if (backTwice.confirm(this, "再按一次返回退出 VANTA")) {
            super.onBackPressed()
        }
    }

    private fun checkRootAsync() {
        val h = Handler(Looper.getMainLooper())
        Thread({
            val ok = RootShell.available()
            h.post {
                if (!isFinishing()) {
                    applyRootRow(ok)
                    if (ok) rootState = ROOT_OK
                }
            }
        }, "fy-rootcheck").start()
    }

    private fun dot(color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setShape(GradientDrawable.OVAL)
        d.setColor(color)
        return d
    }

    private companion object {
        /* root 状态：0=未知 1=检测中 2=可用 3=不可用 */
        const val ROOT_UNKNOWN = 0
        const val ROOT_CHECKING = 1
        const val ROOT_OK = 2
        const val ROOT_DENIED = 3
    }
}
