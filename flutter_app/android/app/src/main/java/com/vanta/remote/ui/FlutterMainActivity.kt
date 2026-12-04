package com.vanta.remote.ui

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
