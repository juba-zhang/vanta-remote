package com.vanta.remote.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

import com.vanta.remote.host.HostCore
import com.vanta.remote.host.HostService
import com.vanta.remote.net.AccountClient
import com.vanta.remote.util.AccountStore

/**
 * 账号页（对接统一账号服务）：
 *   未登录 → 用户名 / 密码，登录或注册
 *   已登录 → 账号信息 + 本机设备 ID / 验证码 + 设备列表（连接 / 改名 / 删除）
 *
 * 服务地址是 AccountClient.API_BASE 常量，界面里不给改。
 * 所有网络调用都在后台线程，结果回主线程刷新。
 */
class AccountActivity : Activity() {

    /** 退出时淡出，和 Flutter 外壳的淡入接上，避免整屏硬切。 */
    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    /** 允许抛受检异常的任务，给 runAsync 用 */
    private fun interface AcctTask {
        fun run()
    }

    private val ui = Handler(Looper.getMainLooper())

    private lateinit var contentBox: LinearLayout
    private var deviceBox: LinearLayout? = null
    private var statusText: TextView? = null
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private var submitBtn: TextView? = null
    private var mode = 0 // 0=登录 1=注册
    private var busy = false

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

        val head = Ui.row(this)
        val back = Ui.text(this, "‹", 24f, Ui.TEXT_DIM)
        back.setPadding(0, 0, Ui.dp(this, 10f), 0)
        back.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                finish()
            }
        })
        head.addView(back)
        val headCol = Ui.column(this)
        headCol.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headCol.addView(Ui.kicker(this, "账号"))
        val title = Ui.hero(this, "VANTA 账号")
        title.setPadding(0, Ui.dp(this, 4f), 0, 0)
        headCol.addView(title)
        head.addView(headCol)
        root.addView(head)

        val sub = Ui.text(this, "登录后设备列表跟着账号走 · " + AccountClient.API_BASE,
                12f, Ui.TEXT_DIM)
        sub.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 16f))
        root.addView(sub)

        contentBox = Ui.column(this)
        root.addView(contentBox, Ui.lpMatchWrap())

        setContentView(scroll)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /* ------------------------------ 渲染 ------------------------------ */

    private fun render() {
        contentBox.removeAllViews()
        val s = AccountStore.load(this)
        if (s.loggedIn()) {
            renderLoggedIn(s)
        } else {
            renderLoginForm(s)
        }
    }

    private fun renderLoginForm(s: AccountStore.Snapshot) {
        val card = Ui.card(this)
        card.addView(Ui.cardTitle(this, "登录 / 注册"))

        val seg = Ui.segmented(this, arrayOf("登录", "注册"), mode,
                object : Ui.OnSegmentChanged {
                    override fun onChanged(index: Int) {
                        mode = index
                        submitBtn?.setText(if (index == 1) "注册并登录" else "登录")
                    }
                })
        card.addView(seg, Ui.lpMatchWrap())

        card.addView(Ui.space(this, 12f))
        card.addView(Ui.caption(this, "用户名"))
        usernameInput = Ui.input(this, "用户名")
        usernameInput.setSingleLine(true)
        if (s.username.isNotEmpty()) usernameInput.setText(s.username)
        card.addView(usernameInput, Ui.lpMatchWrap())

        card.addView(Ui.space(this, 10f))
        card.addView(Ui.caption(this, "密码"))
        passwordInput = Ui.input(this, "密码")
        passwordInput.setSingleLine(true)
        passwordInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(passwordInput, Ui.lpMatchWrap())

        card.addView(Ui.space(this, 14f))
        val btn = Ui.primaryButton(this, if (mode == 1) "注册并登录" else "登录",
                object : View.OnClickListener {
                    override fun onClick(v: View) {
                        doSubmit()
                    }
                })
        submitBtn = btn
        card.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f)))

        val st = Ui.text(this, "", 12.5f, Ui.TEXT_DIM)
        statusText = st
        st.setPadding(0, Ui.dp(this, 10f), 0, 0)
        card.addView(st)

        contentBox.addView(card, Ui.lpMatchWrap())

        val tip = Ui.faint(this, "token 有效期 7 天，登录状态保存在本机；服务地址是内置常量。")
        tip.setPadding(0, Ui.dp(this, 12f), 0, 0)
        contentBox.addView(tip)
    }

    private fun renderLoggedIn(s: AccountStore.Snapshot) {
        val card = Ui.card(this)
        card.addView(Ui.cardTitle(this, "已登录"))

        val name = Ui.text(this, s.displayName(), 20f, Ui.TEXT)
        name.setTypeface(Ui.SANS_MED)
        name.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 2f))
        card.addView(name)

        card.addView(Ui.kvRow(this, "UID", if (s.uid.isEmpty()) "—" else s.uid))
        card.addView(Ui.kvRow(this, "登录有效期", remainText(s.remainSecs())))
        card.addView(Ui.kvRow(this, "本机设备 ID", if (s.deviceId.isEmpty())
            AccountStore.ensureDeviceId(this) else s.deviceId))
        card.addView(Ui.kvRow(this, "被控验证码",
                if (s.verifyCode.isEmpty()) "未上报" else s.verifyCode))

        card.addView(Ui.space(this, 10f))
        val running = HostService.isRunning()
        val hostBtn = Ui.primaryButton(this, if (running) "停止被控" else "设为被控（显示验证码）",
                object : View.OnClickListener {
                    override fun onClick(v: View) {
                        toggleHost()
                    }
                })
        card.addView(hostBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))

        card.addView(Ui.space(this, 8f))
        val logout = Ui.secondaryButton(this, "退出登录", object : View.OnClickListener {
            override fun onClick(v: View) {
                AccountStore.clear(this@AccountActivity)
                HostService.stopCurrent()
                mode = 0
                render()
            }
        })
        card.addView(logout, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))

        val st = Ui.text(this, "", 12.5f, Ui.TEXT_DIM)
        statusText = st
        st.setPadding(0, Ui.dp(this, 10f), 0, 0)
        card.addView(st)

        contentBox.addView(card, Ui.lpMatchWrap())

        val devCard = Ui.card(this)
        val devHead = Ui.row(this)
        devHead.addView(Ui.caption(this, "账号设备"))
        val refreshWrap = Ui.row(this)
        refreshWrap.setGravity(Gravity.END)
        refreshWrap.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = Ui.text(this, "刷新", 12.5f, Ui.ACCENT)
        refresh.setTypeface(Ui.SANS_MED)
        refresh.setPadding(Ui.dp(this, 8f), Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        refresh.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                doList()
            }
        })
        refreshWrap.addView(refresh)
        devHead.addView(refreshWrap)
        devCard.addView(devHead)

        val box = Ui.column(this)
        deviceBox = box
        box.setPadding(0, Ui.dp(this, 8f), 0, 0)
        devCard.addView(box)
        val dlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        dlp.topMargin = Ui.dp(this, 12f)
        contentBox.addView(devCard, dlp)

        doList()
    }

    /* ------------------------------ 动作 ------------------------------ */

    private fun doSubmit() {
        if (busy) return
        val username = usernameInput.text.toString().trim()
        val password = passwordInput.text.toString()
        if (username.length == 0) {
            toast("请填用户名")
            return
        }
        if (password.length < 6) {
            toast("密码至少 6 位")
            return
        }
        setBusy(true)
        val m = mode
        Thread(object : Runnable {
            override fun run() {
                try {
                    val r = if (m == 1)
                        AccountClient.register(username, password)
                    else
                        AccountClient.login(username, password)
                    val token = r.str("token")
                    val uid = r.uid()
                    if (token == null || token.length == 0) {
                        throw AccountClient.ApiException("服务没有返回 token")
                    }
                    AccountStore.saveLogin(this@AccountActivity, token, uid, username)
                    AccountStore.ensureDeviceId(this@AccountActivity)
                    ui.post(object : Runnable {
                        override fun run() {
                            setBusy(false)
                            render()
                        }
                    })
                } catch (e: Exception) {
                    ui.post(object : Runnable {
                        override fun run() {
                            setBusy(false)
                            val st = statusText
                            if (st != null) {
                                st.setText(text(e))
                                st.setTextColor(Ui.ERR)
                            }
                        }
                    })
                }
            }
        }, "vanta-acct-login").start()
    }

    /** 开关被控服务；被控服务里的心跳线程会把 PIN 换成账号下发的验证码 */
    private fun toggleHost() {
        try {
            val i = Intent(this, HostService::class.java)
            if (HostService.isRunning()) {
                i.setAction(HostService.ACTION_STOP)
                startService(i)
                HostService.stopCurrent()
                toast("已停止被控")
            } else {
                i.setAction(HostService.ACTION_START)
                i.putExtra(HostService.EXTRA_MODE, "lan")
                i.putExtra(HostService.EXTRA_PORT, HostCore.DEFAULT_PORT)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
                else startService(i)
                toast("已开启被控，验证码稍后显示")
            }
        } catch (t: Throwable) {
            toast("操作失败：" + t.message)
        }
        ui.postDelayed(object : Runnable {
            override fun run() {
                render()
            }
        }, 1500L)
    }

    private fun doList() {
        val s = AccountStore.load(this)
        if (!s.loggedIn() || deviceBox == null) return
        Thread(object : Runnable {
            override fun run() {
                try {
                    val list = AccountClient.devices(s.token)
                    ui.post(object : Runnable {
                        override fun run() {
                            renderDevices(s, list)
                        }
                    })
                } catch (e: Exception) {
                    ui.post(object : Runnable {
                        override fun run() {
                            val st = statusText
                            if (st != null) {
                                st.setText(text(e))
                                st.setTextColor(Ui.ERR)
                            }
                        }
                    })
                }
            }
        }, "vanta-acct-list").start()
    }

    private fun renderDevices(me: AccountStore.Snapshot, list: List<AccountClient.Device>) {
        val box = deviceBox ?: return
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(Ui.text(this, "还没有设备 · 在被控的手机/电脑上打开 VANTA 并设为被控", 12.5f, Ui.TEXT_FAINT))
            return
        }
        for (d in list) {
            val self = d.deviceId == me.deviceId
            val row = Ui.row(this)
            row.setBackground(Ui.rowBackground(this))
            row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 12f), Ui.dp(this, 14f), Ui.dp(this, 12f))
            row.setClickable(true)
            row.setFocusable(true)
            val rlp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            rlp.bottomMargin = Ui.dp(this, 8f)
            row.setLayoutParams(rlp)

            val dot = Ui.dot(this, if (d.online) Ui.OK else Ui.TEXT_FAINT, 8)
            val dotLp = dot.layoutParams as LinearLayout.LayoutParams
            dotLp.gravity = Gravity.CENTER_VERTICAL
            dotLp.rightMargin = Ui.dp(this, 10f)
            row.addView(dot)

            val col = Ui.column(this)
            col.setLayoutParams(LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val t = Ui.text(this, (if (d.name.isEmpty()) d.deviceId else d.name) + (if (self) "（本机）" else ""),
                    14.5f, Ui.TEXT)
            t.setTypeface(Ui.SANS_MED)
            col.addView(t)
            val sub = StringBuilder(if (d.online) "在线" else "离线")
            sub.append(" · ").append(d.deviceId)
            if (d.verifyCode != null && d.verifyCode.length > 0) sub.append(" · 验证码 ").append(d.verifyCode)
            val s2 = Ui.text(this, sub.toString(), 11.5f, Ui.TEXT_DIM)
            s2.setPadding(0, Ui.dp(this, 3f), 0, 0)
            col.addView(s2)
            row.addView(col)

            val open = Ui.text(this, if (self) "—" else "连接 ›", 13f, if (self) Ui.TEXT_FAINT else Ui.ACCENT)
            open.setTypeface(Ui.SANS_MED)
            open.setPadding(Ui.dp(this, 10f), 0, 0, 0)
            row.addView(open)

            row.setOnLongClickListener(object : View.OnLongClickListener {
                override fun onLongClick(v: View): Boolean {
                    showDeviceMenu(d, self)
                    return true
                }
            })
            if (!self) {
                row.setOnClickListener(object : View.OnClickListener {
                    override fun onClick(v: View) {
                        connectToDevice(d, "")
                    }
                })
            }
            box.addView(row)
        }
        val tip = Ui.text(this, "点设备先校验再连；长按可改名 / 删除", 11.5f, Ui.TEXT_FAINT)
        tip.setPadding(Ui.dp(this, 2f), Ui.dp(this, 4f), 0, 0)
        box.addView(tip)
    }

    private fun showDeviceMenu(d: AccountClient.Device, self: Boolean) {
        val items = if (self) arrayOf<CharSequence>("重命名") else arrayOf<CharSequence>("重命名", "删除")
        AlertDialog.Builder(this)
                .setTitle(d.name)
                .setItems(items, object : DialogInterface.OnClickListener {
                    override fun onClick(dialog: DialogInterface, which: Int) {
                        if (which == 0) renameDevice(d)
                        else deleteDevice(d)
                    }
                })
                .show()
    }

    private fun renameDevice(d: AccountClient.Device) {
        val input = Ui.input(this, "新的设备名")
        input.setText(d.name)
        AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("保存", object : DialogInterface.OnClickListener {
                    override fun onClick(dialog: DialogInterface, which: Int) {
                        val name = input.text.toString().trim()
                        if (name.length == 0) return
                        runAsync(AcctTask {
                            val s = AccountStore.load(this@AccountActivity)
                            AccountClient.rename(s.token, d.deviceId, name)
                        }, "已改名")
                    }
                })
                .setNegativeButton("取消", null)
                .show()
    }

    private fun deleteDevice(d: AccountClient.Device) {
        AlertDialog.Builder(this)
                .setTitle("删除设备")
                .setMessage("确认从账号里删除「" + (if (d.name.isEmpty()) d.deviceId else d.name) + "」？")
                .setPositiveButton("删除", object : DialogInterface.OnClickListener {
                    override fun onClick(dialog: DialogInterface, which: Int) {
                        runAsync(AcctTask {
                            val s = AccountStore.load(this@AccountActivity)
                            AccountClient.delete(s.token, d.deviceId)
                        }, "已删除")
                    }
                })
                .setNegativeButton("取消", null)
                .show()
    }

    /** 先 lookup 校验（同账号免码），失败再让用户填 6 位验证码 */
    private fun connectToDevice(d: AccountClient.Device, code: String) {
        val s = AccountStore.load(this)
        if (!s.loggedIn()) return
        Thread(object : Runnable {
            override fun run() {
                try {
                    val verify = AccountClient.lookup(s.token, d.deviceId, code)
                    val pin = verify.ifEmpty { code }
                    ui.post(object : Runnable {
                        override fun run() {
                            openController(d, pin)
                        }
                    })
                } catch (e: Exception) {
                    ui.post(object : Runnable {
                        override fun run() {
                            if (code.length > 0) {
                                toast("校验失败：" + text(e))
                                return
                            }
                            askCode(d)
                        }
                    })
                }
            }
        }, "vanta-acct-lookup").start()
    }

    private fun askCode(d: AccountClient.Device) {
        val input = Ui.input(this, "6 位验证码")
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER)
        if (d.verifyCode != null) input.setText(d.verifyCode)
        AlertDialog.Builder(this)
                .setTitle("输入验证码")
                .setMessage("同账号免验证码；如果提示需要，请让对方报一下 6 位验证码")
                .setView(input)
                .setPositiveButton("连接", object : DialogInterface.OnClickListener {
                    override fun onClick(dialog: DialogInterface, which: Int) {
                        val v = input.text.toString().replace(Regex("\\D"), "")
                        if (v.length != 6) {
                            toast("验证码要 6 位数字")
                            return
                        }
                        connectToDevice(d, v)
                    }
                })
                .setNegativeButton("取消", null)
                .show()
    }

    private fun openController(d: AccountClient.Device, code: String) {
        val fy = getSharedPreferences("fy", Context.MODE_PRIVATE)
        val relayHost = fy.getString("relay_host", "")
        val relayPort = fy.getInt("relay_port", 9000)
        val tls = fy.getBoolean("relay_tls", false)

        val i = Intent(this, ControllerActivity::class.java)
        i.putExtra("prefill", true)
        i.putExtra("relay_host", relayHost)
        i.putExtra("relay_port", relayPort)
        i.putExtra("device_code", d.deviceId)
        i.putExtra("pin", if (code.length > 0) code else (d.verifyCode ?: ""))
        i.putExtra("relay_tls", tls)
        startActivity(i)
        if (relayHost == null || relayHost.length == 0) {
            toast("还没配中继地址：控制端页里填一下中继服务器")
        }
    }

    /* ------------------------------ 工具 ------------------------------ */

    private fun runAsync(work: AcctTask, okTip: String) {
        Thread(object : Runnable {
            override fun run() {
                try {
                    work.run()
                    ui.post(object : Runnable {
                        override fun run() {
                            toast(okTip)
                            doList()
                        }
                    })
                } catch (e: Exception) {
                    ui.post(object : Runnable {
                        override fun run() {
                            toast(text(e))
                        }
                    })
                }
            }
        }, "vanta-acct-op").start()
    }

    private fun setBusy(b: Boolean) {
        busy = b
        val btn = submitBtn
        if (btn != null) {
            btn.isEnabled = !b
            btn.alpha = if (b) 0.5f else 1f
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private fun remainText(secs: Long): String {
            if (secs <= 0) return "已过期"
            val d = secs / 86400
            val h = (secs % 86400) / 3600
            if (d > 0) return "$d 天 $h 小时"
            return Math.max(1L, h).toString() + " 小时"
        }

        private fun text(e: Exception): String {
            val m = e.message
            return if (m == null || m.length == 0) e.javaClass.simpleName else m
        }
    }
}
