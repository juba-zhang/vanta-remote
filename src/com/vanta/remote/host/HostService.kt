package com.vanta.remote.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.vanta.remote.net.AccountClient
import com.vanta.remote.ui.HostActivity
import com.vanta.remote.util.AccountStore
import com.vanta.remote.util.Util

/**
 * 被控端前台服务。
 *
 * 两种传输通道同时开启（自动模式）：
 *  - 局域网：本地端口监听，控制端探活成功就直连；
 *  - 中继：连公网中继登记设备码，跨网/被 AP 隔离时兜底。
 *
 * 两条通道会话层代码完全相同（Session 只认一条已建立的 Socket）。
 *
 * 必须前台运行：Android 8+ 后台服务会被杀，而抓屏/注入需要长期稳定。
 * 通知栏常驻是刻意的——被控端用户随时能看到「正在被远程控制」。
 */
class HostService : Service(), PinGate {

    private var pin: String = ""
    private var port: Int = HostCore.DEFAULT_PORT
    private var ttlMin: Int = 0
    private var ttlThread: Thread? = null

    @Volatile
    private var relayHostCached: String? = null

    @Volatile
    private var relayPortCached: Int = 0

    @Volatile
    private var deviceCached: String? = null

    @Volatile
    private var tlsCached: Boolean = false

    private var mode: String = "auto"
    private var bitrate: Int = 0
    private var notifThread: Thread? = null
    private var acctThread: Thread? = null

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action: String? = if (intent == null) ACTION_START else intent.action
        if (ACTION_STOP == action) {
            stopAll()
            stopForeground(true)
            stopSelf()
            return Service.START_NOT_STICKY
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_PROJECTION_ONLY, false)) {
            startForegroundProjection()
            return Service.START_NOT_STICKY
        }
        if (intent != null) {
            val p = intent.getStringExtra(EXTRA_PIN)
            if (p != null && p.length > 0) pin = p
            port = intent.getIntExtra(EXTRA_PORT, HostCore.DEFAULT_PORT)
            val m = intent.getStringExtra(EXTRA_MODE)
            if (m != null) mode = m
            bitrate = intent.getIntExtra(EXTRA_BITRATE, 0)
            HostCore.codec = intent.getIntExtra(EXTRA_CODEC, HostCore.codec)
            HostCore.audioEnabled = intent.getBooleanExtra(EXTRA_AUDIO, HostCore.audioEnabled)
            ttlMin = intent.getIntExtra(EXTRA_TTL_MIN, 0)
            HostCore.pinTtlMin = ttlMin
            if (intent.getBooleanExtra(EXTRA_RENEW, false)) {
                renewPin()
            } else if (ttlMin > 0) {
                HostCore.pinExpiresAt = System.currentTimeMillis() + ttlMin * 60000L
                HostCore.pinExpired = false
            } else {
                HostCore.pinExpiresAt = 0
                HostCore.pinExpired = false
            }
            val dev = intent.getStringExtra(EXTRA_DEVICE)
            if (!dev.isNullOrEmpty()) HostCore.deviceCode = dev
            HostCore.oneTimeCode = intent.getBooleanExtra(EXTRA_ONETIME, HostCore.oneTimeCode)
        }
        startForeground(NOTIFICATION_ID, buildNotification("等待控制端连接…"))
        // 局域网监听永远开机：自动模式下控制端会先探活局域网，能连就直连
        if (server == null) startServer()
        // 中继也一并登记：现在中继地址与设备码都能自动算出来，不再看 mode
        startRelayFromPrefs(intent)
        startNotificationLoop()
        startTtlWatcher()
        startAccountHeartbeat()
        if (HostCore.pinTtlMin > 0) {
            HostCore.log("PIN 有效期 " + HostCore.pinTtlMin + " 分钟"
                    + (if (HostCore.pinExpired) "（当前已过期）" else ""))
        }
        return Service.START_STICKY
    }

    /**
     * 中继登记参数，优先级：这次 Intent → 偏好设置 → 账号服务地址推导。
     * 账号服务与中继跑在同一台机器上，所以 API_BASE 的 host 就是中继地址。
     */
    private fun startRelayFromPrefs(intent: Intent?) {
        val p = getSharedPreferences("fy", Context.MODE_PRIVATE)
        var host = intent?.getStringExtra(EXTRA_RELAY_HOST)?.trim().orEmpty()
        if (host.isEmpty()) host = (p.getString("relay_host", "") ?: "").trim()
        if (host.isEmpty()) host = AccountClient.relayHostOf(AccountClient.API_BASE)
        var relayPort = 0
        if (intent != null) relayPort = intent.getIntExtra(EXTRA_RELAY_PORT, 0)
        if (relayPort <= 0) relayPort = p.getInt("relay_port", 0)
        if (relayPort <= 0) relayPort = 9000
        var tls = p.getBoolean("relay_tls", true)
        if (intent != null && intent.hasExtra(EXTRA_TLS)) {
            tls = intent.getBooleanExtra(EXTRA_TLS, true)
        }
        var dev = HostCore.deviceCode
        if (dev.isEmpty()) {
            val s = AccountStore.load(this)
            if (s.loggedIn()) dev = AccountStore.ensureDeviceId(this) ?: ""
        }
        if (dev.isEmpty()) dev = p.getString("device_code", "") ?: ""
        if (host.isEmpty() || dev.isEmpty()) {
            HostCore.log("中继参数不全（地址或设备码为空），本次只开局域网监听")
            return
        }
        // 账号模式下设备身份就是账号里的 device_id（控制端按它查中继），
        // 一次性设备码会让控制端永远找不到设备，所以这里强制关掉。
        val acc = AccountStore.load(this)
        if (acc.loggedIn() && dev == AccountStore.ensureDeviceId(this)) {
            HostCore.oneTimeCode = false
        }
        // 中继握手必须带 PIN：刚启动时心跳还没跑过，pin 可能为空，
        // 先用账号下发的验证码，没有就临时随机一个（心跳拿到验证码后会重新登记）。
        if (pin.isEmpty()) {
            val cached = AccountStore.load(this).verifyCode
            pin = if (cached.length >= 4) cached else Util.randomPin(6)
            HostCore.pin = pin
            HostCore.log("中继登记用 PIN " + pin)
        }
        startRelay(host, relayPort, dev, tls)
    }

    /* ---------------- PinGate ---------------- */

    override fun currentPin(): String {
        return pin
    }

    override fun expired(): Boolean {
        return HostCore.pinExpired
    }

    /** 重新生效：自定义 PIN 解锁并重置计时；随机 PIN 直接换一个新的。 */
    @Synchronized
    private fun renewPin() {
        val custom = customPinFromPrefs().isNotEmpty()
        if (!custom) {
            pin = Util.randomPin(6)
            HostCore.log("已生成新 PIN: " + pin)
        } else {
            pin = customPinFromPrefs()
        }
        HostCore.log("PIN 已重新生效: " + pin
                + (if (ttlMin > 0) "（有效期 " + ttlMin + " 分钟）" else "（永久）"))
        HostCore.pin = pin
        HostCore.pinExpired = false
        HostCore.pinExpiresAt = if (ttlMin > 0) System.currentTimeMillis() + ttlMin * 60000L else 0
        if (relayHostCached != null) {
            // 中继侧登记的是旧 PIN，需要重新登记
            restartRelay()
        }
        HostCore.notifyChanged()
    }

    private fun customPinFromPrefs(): String {
        return getSharedPreferences("fy", Context.MODE_PRIVATE).getString("custom_pin", "") ?: ""
    }

    private fun startTtlWatcher() {
        if (ttlThread != null) return
        val t = Thread(object : Runnable {
            override fun run() {
                while (HostService.isRunning()) {
                    try {
                        Thread.sleep(1000)
                    } catch (_: InterruptedException) {
                        return
                    }
                    val exp = HostCore.pinExpiresAt
                    if (exp <= 0) continue
                    if (System.currentTimeMillis() < exp) continue
                    if (HostCore.pinExpired) continue
                    val custom = this@HostService.customPinFromPrefs().isNotEmpty()
                    if (custom) {
                        HostCore.pinExpired = true
                        HostCore.log("自定义 PIN 已过期，已停止接受新连接（点按 PIN 可重新生效）")
                        HostCore.notifyChanged()
                    } else {
                        HostCore.log("PIN 有效期到，自动更换新 PIN")
                        this@HostService.renewPin()
                    }
                }
            }
        }, "fy-pin-ttl")
        ttlThread = t
        t.isDaemon = true
        t.start()
    }

    private fun restartRelay() {
        val h = relayHostCached
        val p = relayPortCached
        val d = if (HostCore.deviceCode.length > 0) HostCore.deviceCode else deviceCached
        val t = tlsCached
        val r = relay
        if (r != null) {
            r.stop()
            relay = null
        }
        if (h != null && d != null) startRelay(h, p, d, t)
    }

    private fun startServer() {
        try {
            val s = HostServer(this, this, port)
            s.start()
            server = s
        } catch (t: Throwable) {
            HostCore.log("启动失败: " + t)
            HostCore.lastError = t.toString()
            stopForeground(true)
            stopSelf()
        }
    }

    private fun startRelay(relayHost: String?, relayPort: Int, device: String?, tls: Boolean) {
        if (relay != null) return
        if (relayHost == null || relayHost.trim().length == 0 || device == null || device.length == 0) {
            HostCore.log("中继参数不完整：需要中继地址与设备码")
            return
        }
        relayHostCached = relayHost.trim()
        relayPortCached = relayPort
        deviceCached = device
        tlsCached = tls
        val r = RelayHost(this, pin, relayHost.trim(), relayPort, tls, device,
            object : RelayHost.Log {
                override fun log(s: String) {
                    HostCore.log(s)
                }
            })
        r.start()
        relay = r
    }

    private fun startNotificationLoop() {
        if (notifThread != null) return
        val t = Thread(object : Runnable {
            override fun run() {
                while (HostService.isRunning()) {
                    try {
                        val text: String
                        if (HostCore.clientConnected) {
                            text = "正在被控制: " + HostCore.clientInfo
                        } else if (HostService.relay != null) {
                            text = "局域网 " + HostCore.port + " · 中继已登记 · 设备码 " + HostCore.deviceCode +
                                    " · PIN " + (if (HostCore.pin.isEmpty()) "(无)" else HostCore.pin)
                        } else if (HostCore.pinExpired) {
                            text = "PIN 已过期 · 回到应用可重新生成"
                        } else {
                            text = "PIN " + (if (HostCore.pin.isEmpty()) "(无)" else HostCore.pin) +
                                    " · 端口 " + HostCore.port + " · 等待连接" +
                                    (if (HostCore.pinExpiresAt > 0) " · 限时" else "")
                        }
                        val nm = this@HostService.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIFICATION_ID, this@HostService.buildNotification(text))
                    } catch (_: Throwable) {
                    }
                    try {
                        Thread.sleep(2000)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }, "fy-notif")
        notifThread = t
        t.isDaemon = true
        t.start()
    }

    private fun stopAll() {
        val at = acctThread
        if (at != null) {
            at.interrupt()
            acctThread = null
        }
        val s = server
        if (s != null) {
            s.stop()
            server = null
        }
        val r = relay
        if (r != null) {
            r.stop()
            relay = null
        }
        // 停服务前恢复亮度（必须在关闭 RootShell 之前）
        PrivacyCurtain.restore(this)
        RootShell.get().close()
        HostCore.running = false
        HostCore.clientConnected = false
        HostCore.notifyChanged()
    }

    /**
     * 账号心跳：本机作为被控端在线时上报 /api/device/report，拿 6 位 verify_code，
     * 并把被控服务的 PIN 同步成这个验证码（控制端用账号里的验证码即可连）。
     * 每 25 秒一次（服务端给了间隔就按服务端的，上限 25 秒）；没登录就空转。
     */
    private fun startAccountHeartbeat() {
        if (acctThread != null) return
        val t = Thread(object : Runnable {
            override fun run() {
                while (HostService.isRunning()) {
                    var sleepSecs = 25
                    try {
                        val s = AccountStore.load(this@HostService)
                        if (s.loggedIn()) {
                            val dev = AccountStore.ensureDeviceId(this@HostService)
                            val name: String = Build.MODEL ?: "Android"
                            // 带上局域网候选地址与监听端口，控制端据此做 TCP 探活决定直连还是中继
                            val lan = Util.privateIpsCsv()
                            val r = AccountClient.reportDevice(s.token, dev, name, lan, port)
                            if (lan.isEmpty()) {
                                HostCore.log("本机没有私网地址，控制端只能走中继")
                            }
                            AccountStore.saveVerifyCode(this@HostService, r.verifyCode)
                            val changed = this@HostService.pin != r.verifyCode
                            this@HostService.pin = r.verifyCode
                            HostCore.pin = r.verifyCode
                            // 中继登记时绑定的是旧 PIN，换成账号验证码后要重新登记，
                            // 否则控制端拿验证码走中继会被拒
                            if (changed && relay != null) {
                                HostCore.log("PIN 已同步账号验证码，重新登记中继")
                                restartRelay()
                            }
                            HostCore.notifyChanged()
                            sleepSecs = r.heartbeat
                        }
                    } catch (t: Throwable) {
                        val m = t.message
                        HostCore.log("账号上报失败：" + (if (m == null) t.toString() else m))
                    }
                    for (i in 0 until sleepSecs) {
                        if (!HostService.isRunning()) return
                        try {
                            Thread.sleep(1000)
                        } catch (_: InterruptedException) {
                            return
                        }
                    }
                }
            }
        }, "vanta-acct-hb")
        acctThread = t
        t.isDaemon = true
        t.start()
    }

    override fun onDestroy() {
        PrivacyCurtain.restore(this)
        stopAll()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "被控会话",
                NotificationManager.IMPORTANCE_LOW)
            ch.setDescription("远程控制被控端时的常驻通知")
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val i = Intent(this, HostActivity::class.java)
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(this, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val b: Notification.Builder
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = Notification.Builder(this, CHANNEL_ID)
        } else {
            b = Notification.Builder(this)
        }
        b.setContentTitle("VANTA · 被控端")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .setContentIntent(pi)
            .setShowWhen(false)
        return b.build()
    }

    companion object {

        const val ACTION_START = "com.vanta.remote.HOST_START"
        const val ACTION_STOP = "com.vanta.remote.HOST_STOP"
        const val EXTRA_PIN = "pin"
    const val EXTRA_PROJECTION_ONLY = "projection_only"
        const val EXTRA_PORT = "port"
        const val EXTRA_MODE = "mode"                          // lan | relay
        const val EXTRA_RELAY_HOST = "relay_host"
        const val EXTRA_RELAY_PORT = "relay_port"
        const val EXTRA_DEVICE = "device_code"
        const val EXTRA_TLS = "relay_tls"
        const val EXTRA_BITRATE = "bitrate"

        /** PIN 有效期（分钟，0=永久） */
        const val EXTRA_TTL_MIN = "pin_ttl_min"

        /** 重新生效：重置有效期；随机模式下顺便换新 PIN */
        const val EXTRA_RENEW = "renew"

        /** 一次性设备码：每次连接成功后自动换新码（中继模式） */
        const val EXTRA_ONETIME = "one_time_code"

        /** 画面编码：0=H.264 1=H.265（走根代理时才有效） */
        const val EXTRA_CODEC = "codec"

        /** 是否允许把系统声音转给控制端 */
        const val EXTRA_AUDIO = "audio_enabled"

        private const val CHANNEL_ID = "fy_host"
        private const val NOTIFICATION_ID = 1001

        private var server: HostServer? = null
        private var relay: RelayHost? = null

        @JvmStatic
        fun isRunning(): Boolean {
            return server != null || relay != null
        }

        /** 仅用于 Activity 侧读取当前实例（同进程）。 */
        @JvmStatic
        fun stopCurrent() {
            val s = server
            if (s != null) {
                s.stop()
                server = null
            }
            val r = relay
            if (r != null) {
                r.stop()
                relay = null
            }
        }
    }
    /** Android 14+ 要求：调用 getMediaProjection 前必须有 mediaProjection 类型的前台服务在跑。 */
    private fun startForegroundProjection() {
        val n = buildNotification("准备转发系统声音…")
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

}
