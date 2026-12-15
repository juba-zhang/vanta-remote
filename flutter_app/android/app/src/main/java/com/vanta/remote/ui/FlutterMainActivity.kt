package com.vanta.remote.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.vanta.remote.host.HostCore
import com.vanta.remote.host.HostService
import com.vanta.remote.host.RelayHost
import com.vanta.remote.host.RootShell
import com.vanta.remote.host.VantaAccessibilityService
import com.vanta.remote.net.AccountClient
import com.vanta.remote.net.Proto
import com.vanta.remote.util.AccountStore
import com.vanta.remote.util.FileHistory
import com.vanta.remote.util.Util
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.Collections
import java.util.HashMap
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Flutter UI 外壳：界面在 Flutter（iOS 风格），真正的远控/被控/账号仍走现有原生 Activity。
 *
 * 通道 vanta/native 支持的方法：
 *   openController / openHost / openAccount
 *   getStatus  -> {loggedIn, username, uid, deviceId, hostRunning, verifyCode, devices[]}
 *   toggleHost {enable} -> {running, verifyCode}
 *   refreshVerifyCode   -> "123456"
 *
 *   账号页（2.4.3 起界面搬进 Flutter，网络与存储仍在原生侧，避免两套 token）：
 *   accountState                -> {loggedIn, username, uid, deviceId, verifyCode, remainSecs, apiBase, hostRunning, expired}
 *   accountSubmit {username, password, register} -> {ok, err, state...}
 *   accountDevices              -> {ok, err, devices[{deviceId,name,os,verifyCode,online,self}]}
 *   accountRename {deviceId, name} / accountDelete {deviceId} -> {ok, err}
 *   accountConnect {deviceId, code} -> {ok, err}
 *   accountLogout               -> {ok}
 *
 *   被控端页（2.4.4 起界面搬进 Flutter，服务/root/日志仍在原生侧）：
 *   hostState      -> 全部被控状态（root/running/pin/mode/日志/接收文件…）
 *   hostStart {customPin, mode, port, relayHost, relayPort, deviceCode, tls, oneTime, useHevc, audioEnabled, ttlMin}
 *   hostStop / hostRenew / hostSave {任意字段} / hostRecheckRoot / hostClearFingerprint / hostClearFiles
 */
class FlutterMainActivity : FlutterActivity() {

    /** root 检测结果缓存：null 表示还没检测过 */
    @Volatile
    private var hostRootOk: Boolean? = null
    @Volatile private var rootChecking = false

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
            .setMethodCallHandler { call, result ->
                try {
                    val args: Map<*, *>? = if (call.arguments is Map<*, *>) call.arguments as Map<*, *> else null
                    when (call.method) {
                        "openController" -> {
                            val i = Intent(this, ControllerActivity::class.java)
                            if (args != null) {
                                var host = str(args["relayHost"])
                                if (host.isEmpty()) host = str(args["host"])
                                var deviceId = str(args["deviceId"])
                                if (deviceId.isEmpty()) deviceId = str(args["deviceCode"])
                                val pin = str(args["pin"])
                                var port = num(args["relayPort"], 9000)
                                if (args["relayPort"] == null) port = num(args["port"], 8899)
                                if (host.isNotEmpty() || deviceId.isNotEmpty()) {
                                    i.putExtra("prefill", false)
                                    i.putExtra("relay_host", host)
                                    i.putExtra("relay_port", port)
                                    i.putExtra("device_code", deviceId)
                                    i.putExtra("pin", pin)
                                    i.putExtra(
                                        "relay_tls",
                                        if (args["relay_tls"] == null) true else bool(args["relay_tls"])
                                    )
                                }
                            }
                            go(i)
                            result.success(true)
                        }

                        "openHost" -> {
                            go(Intent(this, HostActivity::class.java))
                            result.success(true)
                        }

                        "openAccount" -> {
                            go(Intent(this, AccountActivity::class.java))
                            result.success(true)
                        }

                        "getStatus" -> result.success(statusMap())

                        "toggleHost" -> {
                            val enable = args != null && bool(args["enable"])
                            if (enable) startHostService() else stopHostService()
                            result.success(hostMap(enable))
                        }

                        "refreshVerifyCode" -> result.success(rotateVerifyCode())

                        /* -------------------- 被控端页（Flutter 界面） -------------------- */

                        "hostState" -> {
                    // 首次进入时后台探测一次 root，避免界面一直显示「检测中…」
                    if (hostRootOk == null && !rootChecking) {
                        rootChecking = true
                        val t = Thread({
                            hostRootOk = RootShell.available()
                            rootChecking = false
                        }, "vanta-flutter-root")
                        t.isDaemon = true
                        t.start()
                    }
                    result.success(hostStateMap())
                }

                        "hostStart" -> result.success(hostStart(args))

                        "hostStop" -> {
                            stopHostService()
                            HostService.stopCurrent()
                            result.success(ok(hostStateMap()))
                        }

                        "hostRenew" -> result.success(hostRenew(args))

                        "hostSave" -> {
                            saveHostForm(args)
                            result.success(ok(hostStateMap()))
                        }

                        "hostRecheckRoot" -> {
                            val t = Thread({
                                val rok = RootShell.available()
                                hostRootOk = rok
                                runOnUiThread {
                                    result.success(hashMapOf<Any?, Any?>("rootOk" to rok))
                                }
                            }, "vanta-flutter-root")
                            t.isDaemon = true
                            t.start()
                        }

                        "hostNewPin" -> {
                            val p = hostPrefs()
                            p.edit().remove("custom_pin").apply()
                            p.edit().putString("host_random_pin", Util.randomPin(6)).apply()
                            result.success(ok(hostStateMap()))
                        }

                        "hostClearFingerprint" -> {
                            RelayHost.clearFingerprint(this)
                            result.success(ok(hostStateMap()))
                        }

                        "hostClearFiles" -> {
                            FileHistory.clear(this)
                            result.success(ok(hostStateMap()))
                        }

                        // 免 root 控制：开无障碍 + 申请投屏授权（都在原生侧完成，Flutter 只调用）
                        "hostOpenAccessibility" -> {
                            VantaAccessibilityService.openSettings(this)
                            result.success(true)
                        }

                        "hostRequestProjection" -> {
                            go(Intent(this, ProjectionPermActivity::class.java))
                            result.success(true)
                        }

                        /* -------------------- 账号页（Flutter 界面） -------------------- */

                        "accountState" -> result.success(accountStateMap())

                        "accountSubmit" -> {
                            val username = str(args?.get("username")).trim()
                            val password = str(args?.get("password"))
                            val register = args != null && bool(args["register"])
                            bg(result) {
                                if (username.isEmpty()) throw AccountClient.ApiException("请填用户名")
                                if (password.length < 6) throw AccountClient.ApiException("密码至少 6 位")
                                val r = if (register) {
                                    AccountClient.register(username, password)
                                } else {
                                    AccountClient.login(username, password)
                                }
                                val token = r.str("token")
                                if (token.isEmpty()) throw AccountClient.ApiException("服务没有返回 token")
                                AccountStore.saveLogin(this, token, r.uid(), username)
                                AccountStore.ensureDeviceId(this)
                                ok(accountStateMap())
                            }
                        }

                        "accountDevices" -> bg(result) {
                            val s = AccountStore.load(this)
                            if (!s.loggedIn()) return@bg ok(hashMapOf("devices" to ArrayList<Any>()))
                            val self = if (s.deviceId.isEmpty()) AccountStore.ensureDeviceId(this) else s.deviceId
                            val rows = ArrayList<Any>()
                            for (d in AccountClient.devices(s.token)) rows.add(deviceRow(d, self))
                            ok(hashMapOf("devices" to rows))
                        }

                        "accountRename" -> {
                            val deviceId = str(args?.get("deviceId"))
                            val name = str(args?.get("name")).trim()
                            bg(result) {
                                if (name.isEmpty()) throw AccountClient.ApiException("名字不能为空")
                                val s = AccountStore.load(this)
                                AccountClient.rename(s.token, deviceId, name)
                                ok(hashMapOf<String, Any?>())
                            }
                        }

                        "accountDelete" -> {
                            val deviceId = str(args?.get("deviceId"))
                            bg(result) {
                                val s = AccountStore.load(this)
                                AccountClient.delete(s.token, deviceId)
                                ok(hashMapOf<String, Any?>())
                            }
                        }

                        "accountConnect" -> {
                            val deviceId = str(args?.get("deviceId"))
                            val code = str(args?.get("code")).trim()
                            bg(result) {
                                val s = AccountStore.load(this)
                                if (!s.loggedIn()) throw AccountClient.ApiException("请先登录")
                                val verify = AccountClient.lookup(s.token, deviceId, code)
                                // 同账号免验证码：优先用服务端下发的当前 verify_code 作为 PIN
                                val pin = verify.ifEmpty { code }
                                runOnUiThread { openControllerFor(deviceId, pin) }
                                ok(hashMapOf<String, Any?>())
                            }
                        }

                        "accountLogout" -> {
                            AccountStore.clear(this)
                            HostService.stopCurrent()
                            result.success(accountStateMap())
                        }

                        else -> result.notImplemented()
                    }
                } catch (t: Throwable) {
                    result.error("native", t.message, null)
                }
            }
    }


    /** 进入原生界面时淡入淡出：整屏切换不硬切，也不像滑动那样在 SurfaceView 上闪黑。 */
    @Suppress("DEPRECATION")
    private fun go(i: Intent) {
        startActivity(i)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
    /* ------------------------------ 账号页 ------------------------------ */

    /** 账号页状态：一次给全，Flutter 侧不用再拼 */
    private fun accountStateMap(): Map<String, Any?> {
        val s = AccountStore.load(this)
        val m = HashMap<String, Any?>()
        m["loggedIn"] = s.loggedIn()
        m["username"] = s.username
        m["uid"] = s.uid
        m["deviceId"] = if (s.deviceId.isEmpty()) AccountStore.ensureDeviceId(this) else s.deviceId
        m["verifyCode"] = s.verifyCode
        m["remainSecs"] = s.remainSecs()
        m["apiBase"] = AccountClient.API_BASE
        m["hostRunning"] = HostService.isRunning()
        m["expired"] = s.expired()
        return m
    }

    private fun deviceRow(d: AccountClient.Device, self: String): Map<String, Any?> {
        val row = HashMap<String, Any?>()
        row["deviceId"] = d.deviceId
        row["name"] = d.name
        row["os"] = d.os
        row["online"] = d.online
        row["verifyCode"] = d.verifyCode
        row["self"] = d.deviceId == self
        return row
    }

    /** 网络调用放后台线程，结果回主线程；异常统一转成 {ok:false, err}。 */
    private fun bg(result: MethodChannel.Result, work: () -> Map<String, Any?>) {
        val t = Thread({
            val out: Map<String, Any?>
            try {
                out = work()
            } catch (t: Throwable) {
                val msg = t.message
                val err = if (msg.isNullOrEmpty()) t.javaClass.simpleName else msg
                runOnUiThread { result.success(hashMapOf<String, Any?>("ok" to false, "err" to err)) }
                return@Thread
            }
            runOnUiThread { result.success(out) }
        }, "vanta-flutter-account")
        t.isDaemon = true
        t.start()
    }

    private fun ok(body: Map<String, Any?>): Map<String, Any?> {
        val m = HashMap<String, Any?>(body)
        m["ok"] = true
        return m
    }

    /** 账号页点设备：先 lookup 通过再进控制页（与原生账号页同一套取中继参数的逻辑）。 */
    private fun openControllerFor(deviceId: String, pin: String) {
        val fy = getSharedPreferences("fy", Context.MODE_PRIVATE)
        var relayHost = fy.getString("relay_host", "") ?: ""
        var relayPort = fy.getInt("relay_port", 9000)
        var tls = fy.getBoolean("relay_tls", false)
        if (relayHost.isEmpty()) {
            // 原生没配过就退回 Flutter 设置页存的中继地址
            val fp = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
            relayHost = fp.getString("flutter.vanta.relayHost", "") ?: ""
            val fpPort = fp.getLong("flutter.vanta.relayPort", 9000L)
            if (fpPort > 0 && fpPort < 65536) relayPort = fpPort.toInt()
            tls = false
        }
        val i = Intent(this, ControllerActivity::class.java)
        i.putExtra("prefill", true)
        i.putExtra("relay_host", relayHost)
        i.putExtra("relay_port", relayPort)
        i.putExtra("device_code", deviceId)
        i.putExtra("pin", pin)
        i.putExtra("relay_tls", tls)
        go(i)
    }

    /* ------------------------------ 被控端页 ------------------------------ */

    private fun hostPrefs() = getSharedPreferences("fy", Context.MODE_PRIVATE)

    /** 该显示的命令 PIN：自定义优先，其次账号验证码，最后本机持久保存的随机码。 */
    private fun hostPin(): String {
        val p = hostPrefs()
        val custom = (p.getString("custom_pin", "") ?: "").trim()
        if (custom.isNotEmpty()) return custom
        val acct = AccountStore.load(this)
        if (acct.token.isNotEmpty() && acct.verifyCode.length == 6) return acct.verifyCode
        var saved = (p.getString("host_random_pin", "") ?: "").trim()
        if (saved.length != 6) {
            saved = Util.randomPin(6)
            p.edit().putString("host_random_pin", saved).apply()
        }
        return saved
    }

    /** 一次给全，Flutter 侧不用自己拼状态。 */
    private fun hostStateMap(): Map<String, Any?> {
        val p = hostPrefs()
        val acct = AccountStore.load(this)
        val running = HostService.isRunning()
        var mode = (p.getString("host_mode", "auto") ?: "auto").trim()
        if (mode != "lan" && mode != "relay") mode = "auto"
        val port = p.getInt("port", HostCore.DEFAULT_PORT)
        val relayPort = p.getInt("relay_port", 9000)
        var relayHost = (p.getString("relay_host", "") ?: "").trim()
        if (relayHost.isEmpty()) relayHost = AccountClient.relayHostOf(AccountClient.API_BASE)
        var device = (p.getString("device_code", "") ?: "").trim()
        if (acct.token.isNotEmpty()) {
            val did = AccountStore.ensureDeviceId(this)
            if (did.isNotEmpty()) device = did
        }
        if (device.isEmpty()) {
            device = Util.randomPin(6)
            p.edit().putString("device_code", device).apply()
        }
        val tls = p.getBoolean("relay_tls", true)
        val ips = Util.localIps()
        val ip = if (ips.isEmpty()) "" else ips[0]
        val effPort = if (running) HostCore.port else port
        val shownCode = if (running && HostCore.deviceCode.isNotEmpty()) HostCore.deviceCode else device
        val lanAddr = if (ip.isEmpty()) "未连接 Wi-Fi" else "$ip:$effPort"
        val addr = when (mode) {
            "relay" -> shownCode
            "lan" -> lanAddr
            else -> "$lanAddr  ·  设备码 $shownCode"
        }

        val m = HashMap<String, Any?>()
        m["rootOk"] = hostRootOk ?: true
        m["rootChecked"] = hostRootOk != null
        m["running"] = running
        m["clientConnected"] = HostCore.clientConnected
        m["pin"] = if (running && HostCore.pin.isNotEmpty()) HostCore.pin else hostPin()
        m["pinExpired"] = HostCore.pinExpired
        m["pinExpiresAt"] = if (running) HostCore.pinExpiresAt else 0L
        m["pinTtlMin"] = if (running) HostCore.pinTtlMin else p.getInt("pin_ttl_min", 0)
        m["mode"] = mode
        m["modeText"] = when (mode) {
            "lan" -> "局域网直连"
            "relay" -> if (tls) "公网中继 · TLS" else "公网中继 · 明文"
            else -> "自动 · 局域网优先，失败走中继"
        }
        m["port"] = port
        m["relayHost"] = relayHost
        m["relayPort"] = relayPort
        m["deviceCode"] = shownCode
        m["tls"] = tls
        m["oneTime"] = p.getBoolean("one_time_code", false)
        m["useHevc"] = p.getBoolean("use_hevc", false)
        m["audioEnabled"] = p.getBoolean("audio_enabled", true)
        m["customPin"] = (p.getString("custom_pin", "") ?: "").trim()
        m["pinFromAccount"] = acct.token.isNotEmpty() && acct.verifyCode.length == 6
        m["lanIp"] = ip
        m["addr"] = addr
        m["fingerprint"] = RelayHost.fingerprint(this) ?: ""
        m["log"] = HostCore.logText()
        m["files"] = hostFileRows()
        m["accEnabled"] = VantaAccessibilityService.isEnabled(this)
        m["accConnected"] = VantaAccessibilityService.connected()
        m["projectionReady"] = HostCore.projection != null
        m["injectMode"] = HostCore.injectMode
        m["captureMode"] = HostCore.captureMode
        return m
    }

    private fun hostFileRows(): List<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        val list = FileHistory.load(this)
        val show = if (list.size > 6) 6 else list.size
        for (i in 0 until show) {
            val e = list[i]
            val r = HashMap<String, Any?>()
            r["name"] = e.name
            r["path"] = e.path
            r["size"] = e.size
            r["sizeText"] = e.sizeText()
            r["at"] = e.at
            out.add(r)
        }
        return out
    }

    private fun saveHostForm(args: Map<*, *>?) {
        if (args == null) return
        val p = hostPrefs()
        val e = p.edit()
        if (args.containsKey("mode")) {
            val m = str(args["mode"])
            e.putString("host_mode", if (m == "lan" || m == "relay") m else "auto")
        }
        if (args.containsKey("port")) {
            val v = num(args["port"], HostCore.DEFAULT_PORT)
            e.putInt("port", if (v in 1..65535) v else HostCore.DEFAULT_PORT)
        }
        if (args.containsKey("relayHost")) e.putString("relay_host", str(args["relayHost"]).trim())
        if (args.containsKey("relayPort")) {
            val v = num(args["relayPort"], 9000)
            e.putInt("relay_port", if (v in 1..65535) v else 9000)
        }
        if (args.containsKey("deviceCode")) e.putString("device_code", str(args["deviceCode"]).trim())
        if (args.containsKey("tls")) e.putBoolean("relay_tls", bool(args["tls"]))
        if (args.containsKey("oneTime")) e.putBoolean("one_time_code", bool(args["oneTime"]))
        if (args.containsKey("useHevc")) e.putBoolean("use_hevc", bool(args["useHevc"]))
        if (args.containsKey("audioEnabled")) {
            val on = bool(args["audioEnabled"])
            e.putBoolean("audio_enabled", on)
            HostCore.audioEnabled = on
        }
        if (args.containsKey("customPin")) {
            val c = str(args["customPin"]).trim()
            if (c.isEmpty()) e.remove("custom_pin") else e.putString("custom_pin", c)
        }
        if (args.containsKey("ttlMin")) {
            val t = num(args["ttlMin"], 0)
            e.putInt("pin_ttl_min", t)
            if (!HostService.isRunning()) HostCore.pinTtlMin = t
        }
        e.apply()
    }

    /** 启动被控服务；表单校验与原生页完全一致。 */
    private fun hostStart(args: Map<*, *>?): Map<String, Any?> {
        if (hostRootOk == false) {
            // 免 root 模式：输入靠无障碍服务，画面靠投屏授权，两者缺一不可
            if (!VantaAccessibilityService.isEnabled(this)) {
                return hashMapOf<String, Any?>("ok" to false,
                        "err" to "未获得 root：请先在「免 root 控制」里开启无障碍服务（只需一次）")
            }
            if (HostCore.projection == null) {
                return hashMapOf<String, Any?>("ok" to false,
                        "err" to "未获得 root：请先点「允许投屏」，否则无法采集画面")
            }
        }
        val p = hostPrefs()
        val custom = str(args?.get("customPin")).trim()
        if (custom.isNotEmpty() &&
            (custom.length < 4 || custom.length > 8 || !custom.matches(Regex("[0-9]+")))
        ) {
            return hashMapOf<String, Any?>("ok" to false, "err" to "自定义 PIN 需为 4-8 位数字")
        }
        saveHostForm(args)
        var mode = (p.getString("host_mode", "auto") ?: "auto").trim()
        if (mode != "lan" && mode != "relay") mode = "auto"
        val port = p.getInt("port", HostCore.DEFAULT_PORT).let { if (it in 1..65535) it else HostCore.DEFAULT_PORT }
        val relayPort = p.getInt("relay_port", 9000).let { if (it in 1..65535) it else 9000 }
        var relayHost = (p.getString("relay_host", "") ?: "").trim()
        if (relayHost.isEmpty()) relayHost = AccountClient.relayHostOf(AccountClient.API_BASE)
        var device = (p.getString("device_code", "") ?: "").trim()
        if (device.isEmpty()) device = hostStateMap()["deviceCode"].toString()
        val tls = p.getBoolean("relay_tls", true)
        val oneTime = p.getBoolean("one_time_code", false)
        val useHevc = p.getBoolean("use_hevc", false)
        val audioEnabled = p.getBoolean("audio_enabled", true)
        val ttlMin = p.getInt("pin_ttl_min", 0)
        val effPin = if (custom.isNotEmpty()) custom else hostPin()

        if (mode == "relay" && (relayHost.isEmpty() || device.isEmpty())) {
            return hashMapOf<String, Any?>("ok" to false, "err" to "请填写中继地址与设备码")
        }

        HostCore.deviceCode = device
        HostCore.oneTimeCode = oneTime
        HostCore.codec = if (useHevc) Proto.CODEC_HEVC else Proto.CODEC_AVC
        HostCore.audioEnabled = audioEnabled
        HostCore.pinTtlMin = ttlMin
        HostCore.clearLogs()

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
            } catch (_: Throwable) {
            }
        }

        val i = Intent(this, HostService::class.java)
        i.action = HostService.ACTION_START
        i.putExtra(HostService.EXTRA_PIN, effPin)
        i.putExtra(HostService.EXTRA_PORT, port)
        i.putExtra(HostService.EXTRA_MODE, mode)
        i.putExtra(HostService.EXTRA_RELAY_HOST, relayHost)
        i.putExtra(HostService.EXTRA_RELAY_PORT, relayPort)
        i.putExtra(HostService.EXTRA_DEVICE, device)
        i.putExtra(HostService.EXTRA_TLS, tls)
        i.putExtra(HostService.EXTRA_TTL_MIN, ttlMin)
        i.putExtra(HostService.EXTRA_ONETIME, oneTime)
        i.putExtra(HostService.EXTRA_CODEC, if (useHevc) Proto.CODEC_HEVC else Proto.CODEC_AVC)
        i.putExtra(HostService.EXTRA_AUDIO, audioEnabled)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        return ok(hostStateMap())
    }

    /** PIN 过期后重新生效（自定义 PIN 走这条）。 */
    private fun hostRenew(args: Map<*, *>?): Map<String, Any?> {
        if (!HostService.isRunning()) return hashMapOf<String, Any?>("ok" to false, "err" to "服务未启动")
        val p = hostPrefs()
        val i = Intent(this, HostService::class.java)
        i.action = HostService.ACTION_START
        i.putExtra(HostService.EXTRA_RENEW, true)
        i.putExtra(HostService.EXTRA_PIN, hostPin())
        i.putExtra(HostService.EXTRA_PORT, p.getInt("port", HostCore.DEFAULT_PORT))
        i.putExtra(HostService.EXTRA_MODE, p.getString("host_mode", "auto"))
        i.putExtra(HostService.EXTRA_RELAY_HOST, p.getString("relay_host", ""))
        i.putExtra(HostService.EXTRA_RELAY_PORT, p.getInt("relay_port", 9000))
        i.putExtra(HostService.EXTRA_DEVICE, p.getString("device_code", ""))
        i.putExtra(HostService.EXTRA_TLS, p.getBoolean("relay_tls", true))
        i.putExtra(HostService.EXTRA_TTL_MIN, p.getInt("pin_ttl_min", 0))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        return ok(hostStateMap())
    }

    /* ------------------------------ 状态 ------------------------------ */

    private fun statusMap(): Map<String, Any> {
        val s = AccountStore.load(this)
        val m = HashMap<String, Any>()
        m["loggedIn"] = s.loggedIn()
        m["username"] = s.username
        m["uid"] = s.uid
        m["deviceId"] = if (s.deviceId.isEmpty()) "—" else s.deviceId
        m["hostRunning"] = HostService.isRunning()
        m["verifyCode"] = if (s.verifyCode.isEmpty()) "------" else s.verifyCode
        // 被控传输方式：首页「允许控制本机」卡片里的分段控件要显示当前值（2.4.11）
        val hm = (hostPrefs().getString("host_mode", "auto") ?: "auto").trim()
        m["hostMode"] = if (hm == "lan" || hm == "relay") hm else "auto"
        m["devices"] = fetchDevices(s.token)
        return m
    }

    /** 云端设备列表；网络调用放到后台线程，最多等 2.5 秒，超时返回已取到的部分。 */
    private fun fetchDevices(token: String): List<Map<String, Any>> {
        val out: MutableList<Map<String, Any>> = Collections.synchronizedList(ArrayList())
        if (token.isEmpty()) return out
        val latch = CountDownLatch(1)
        val t = Thread({
            try {
                for (d in AccountClient.devices(token)) {
                    val row = HashMap<String, Any>()
                    row["device_id"] = d.deviceId
                    row["name"] = d.name
                    row["os"] = d.os
                    row["online"] = d.online
                    row["verify_code"] = d.verifyCode
                    out.add(row)
                }
            } catch (_: Throwable) {
                // 离线/超时：返回空列表，界面显示引导文案
            } finally {
                latch.countDown()
            }
        }, "vanta-flutter-devices")
        t.isDaemon = true
        t.start()
        try {
            latch.await(2500, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return out
    }

    /* ------------------------------ 被控服务 ------------------------------ */

    private fun startHostService() {
        val s = AccountStore.load(this)
        val i = Intent(this, HostService::class.java)
        i.action = HostService.ACTION_START
        if (s.verifyCode.isNotEmpty()) {
            i.putExtra(HostService.EXTRA_PIN, s.verifyCode)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(i)
        } else {
            startService(i)
        }
    }

    private fun stopHostService() {
        val i = Intent(this, HostService::class.java)
        i.action = HostService.ACTION_STOP
        startService(i)
    }

    /** 启动是异步的，先按用户意图回报，下一次 getStatus 再回真实状态。 */
    private fun hostMap(enable: Boolean): Map<String, Any> {
        val s = AccountStore.load(this)
        val m = HashMap<String, Any>()
        m["running"] = enable
        m["verifyCode"] = s.verifyCode
        return m
    }

    /** 被控服务在跑时验证码由云端下发；没在跑就本地滚一个 6 位码。 */
    private fun rotateVerifyCode(): String {
        val s = AccountStore.load(this)
        if (HostService.isRunning() && s.verifyCode.isNotEmpty()) {
            return s.verifyCode
        }
        val code = String.format(Locale.US, "%06d", 100000 + RANDOM.nextInt(900000))
        AccountStore.saveVerifyCode(this, code)
        return code
    }

    /* ------------------------------ 类型转换 ------------------------------ */

    private fun str(o: Any?): String = if (o == null) "" else o.toString()

    private fun num(o: Any?, def: Int): Int {
        if (o is Number) return o.toInt()
        return try {
            o.toString().toInt()
        } catch (_: Throwable) {
            def
        }
    }

    private fun bool(o: Any?): Boolean {
        if (o is Boolean) return o
        return "true" == o.toString()
    }

    companion object {
        private const val CHANNEL = "vanta/native"
        private val RANDOM = Random()
    }
}
