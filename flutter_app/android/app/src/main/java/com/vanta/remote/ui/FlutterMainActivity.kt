package com.vanta.remote.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.vanta.remote.host.HostService
import com.vanta.remote.net.AccountClient
import com.vanta.remote.util.AccountStore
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
 *   openController / openHost / openAccount / openLegacyHome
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
 */
class FlutterMainActivity : FlutterActivity() {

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

                        "openLegacyHome" -> {
                            go(Intent(this, MainActivity::class.java))
                            result.success(true)
                        }

                        "getStatus" -> result.success(statusMap())

                        "toggleHost" -> {
                            val enable = args != null && bool(args["enable"])
                            if (enable) startHostService() else stopHostService()
                            result.success(hostMap(enable))
                        }

                        "refreshVerifyCode" -> result.success(rotateVerifyCode())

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
                                AccountClient.lookup(s.token, deviceId, code)
                                runOnUiThread { openControllerFor(deviceId, code) }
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
                runOnUiThread { result.success(hashMapOf<Any?, Any?>("ok" to false, "err" to err)) }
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
