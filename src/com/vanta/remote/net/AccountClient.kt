package com.vanta.remote.net

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * 账号服务客户端（对接服务端统一接口）。
 *
 * 约定：
 *   - 服务地址固定为常量 API_BASE（界面里不再让用户填）
 *   - 响应统一 {"code":0,"msg":"ok",...}，code != 0 即失败
 *   - 鉴权头 Authorization: Bearer <token>，token 有效期 7 天
 *   - 全部同步阻塞，必须放在后台线程里调用
 */
object AccountClient {

    /** 账号服务地址（换域名只改这一行） */
    /**
     * 账号服务地址：局域网优先，不可达再走 ZeroTier（手机不在家里局域网时用第二个）。
     * 顺序不能反：局域网延迟低，ZeroTier 要过打洞。
     */
    @JvmField
    val API_BASES: Array<String> = arrayOf(
        "http://192.168.1.1:9100",
        "http://10.133.122.188:9100"
    )

    /** 当前生效地址（最近一次成功的那个），界面显示用 */
    @JvmField
    @Volatile
    var API_BASE: String = API_BASES[0]

    /** 从账号服务地址推导中继地址：服务端与中继跑在同一台机器上，端口单独填。 */
    @JvmStatic
    fun relayHostOf(base: String): String {
        return try {
            URL(base).host ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    /** token 有效期 7 天（毫秒） */
    const val TOKEN_TTL_MS = 7L * 24 * 3600 * 1000

    private const val TAG = "vanta-acct"
    private const val TIMEOUT_CONNECT = 5000
    private const val TIMEOUT_READ = 15000

    class ApiException(message: String) : Exception(message)

    /** 一次调用的结果（已校验 code == 0） */
    class Resp(@JvmField val json: Map<String, Any?>) {

        fun str(key: String): String {
            return MiniJson.str(json, key)
        }

        fun lng(key: String, def: Long): Long {
            return MiniJson.lng(json, key, def)
        }

        /** 取 user.uid（服务端是 9 位十六进制字符串），兼容老版本顶层数字 uid */
        @Suppress("UNCHECKED_CAST")
        fun uid(): String {
            val user = json["user"]
            if (user is Map<*, *>) {
                val v = MiniJson.str(user as Map<String, Any?>, "uid")
                if (v.isNotEmpty()) {
                    return v
                }
            }
            return MiniJson.str(json, "uid")
        }
    }

    class Device {
        @JvmField
        var deviceId: String = ""

        @JvmField
        var name: String = ""

        @JvmField
        var os: String = ""

        @JvmField
        var verifyCode: String = ""

        @JvmField
        var online: Boolean = false
    }

    class Report {
        @JvmField
        var verifyCode: String = ""

        @JvmField
        var heartbeat: Int = 25
    }

    /* ------------------------------ 账号 ------------------------------ */

    @JvmStatic
    @Throws(Exception::class)
    fun register(username: String, password: String): Resp {
        val body = LinkedHashMap<String, Any?>()
        body["username"] = username
        body["password"] = password
        return post("/api/register", body, null)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun login(username: String, password: String): Resp {
        val body = LinkedHashMap<String, Any?>()
        body["username"] = username
        body["password"] = password
        return post("/api/login", body, null)
    }

    /* ------------------------------ 设备 ------------------------------ */

    /** 被控端上报：拿 6 位 verify_code + 心跳间隔（上限 25 秒） */
    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun reportDevice(token: String, deviceId: String, name: String,
                     lanIps: String = "", lanPort: Int = 0): Report {
        val body = LinkedHashMap<String, Any?>()
        body["device_id"] = deviceId
        body["name"] = name
        body["os"] = "android-" + android.os.Build.VERSION.RELEASE
        // 局域网候选地址：控制端拿到后逐个 TCP 探活，能连就直连，否则走中继
        body["lan_ips"] = lanIps
        if (lanPort > 0) body["lan_port"] = lanPort
        val r = post("/api/device/report", body, token)
        val out = Report()
        out.verifyCode = r.str("verify_code")
        if (out.verifyCode.isEmpty()) {
            throw ApiException("上报成功但没拿到 verify_code")
        }
        val hb = r.lng("heartbeat", 0L).toInt()
        out.heartbeat = if (hb > 0) Math.min(hb, 25) else 25
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun devices(token: String): List<Device> {
        val r = get("/api/devices", token)
        val out = ArrayList<Device>()
        val arr = MiniJson.list(r.json, "devices")
        for (m in arr) {
            val d = Device()
            d.deviceId = MiniJson.str(m, "device_id")
            d.name = MiniJson.str(m, "name")
            d.os = MiniJson.str(m, "os")
            d.verifyCode = MiniJson.str(m, "verify_code")
            d.online = MiniJson.bool(m, "online")
            out.add(d)
        }
        return out
    }

    /**
     * 连接前校验；同账号免 code（传空串）。
     * 返回服务端最新的 verify_code（被控端握手/中继登记用的 PIN）；
     * 同账号免验证码连接时直接拿它握手，用户无需输入 PIN。
     */
    @JvmStatic
    @Throws(Exception::class)
    fun lookup(token: String, deviceId: String, code: String?): String {
        val q = "?device_id=" + enc(deviceId) + "&code=" + enc(if (code == null) "" else code)
        val r = get("/api/device/lookup" + q, token)
        @Suppress("UNCHECKED_CAST")
        val dev = r.json["device"] as? Map<String, Any?>
        return if (dev != null) MiniJson.str(dev, "verify_code") else MiniJson.str(r.json, "verify_code")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun rename(token: String, deviceId: String, name: String) {
        val body = LinkedHashMap<String, Any?>()
        body["device_id"] = deviceId
        body["name"] = name
        post("/api/device/rename", body, token)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun delete(token: String, deviceId: String) {
        val body = LinkedHashMap<String, Any?>()
        body["device_id"] = deviceId
        post("/api/device/delete", body, token)
    }

    /* ------------------------------ HTTP ------------------------------ */

    @Throws(Exception::class)
    private fun post(path: String, body: Map<String, Any?>, token: String?): Resp {
        return call(path, "POST", toJson(body), token)
    }

    @Throws(Exception::class)
    private fun get(path: String, token: String?): Resp {
        return call(path, "GET", null, token)
    }

    @Throws(Exception::class)
    private fun call(path: String, method: String, payload: String?, token: String?): Resp {
        var last: IOException? = null
        // 已记录的地址优先试，避免每次都等局域网超时
        val first = API_BASE
        for (i in API_BASES.indices) {
            val base = if (i == 0) first else API_BASES[i]
            if (i > 0 && base == first) {
                continue
            }
            try {
                val r = callOnce(base, path, method, payload, token)
                if (base != API_BASE) {
                    API_BASE = base
                    Log.i(TAG, "账号服务切换到 " + base)
                }
                return r
            } catch (e: IOException) {
                last = e
                Log.w(TAG, "账号服务 " + base + " 不可达: " + e.message)
            }
        }
        val err = last
        if (err != null) throw err
        throw ApiException("账号服务不可达")
    }

    @Throws(Exception::class)
    private fun callOnce(base: String, path: String, method: String, payload: String?, token: String?): Resp {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = TIMEOUT_CONNECT
        c.readTimeout = TIMEOUT_READ
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "VANTA-Android")
        if (token != null && token.isNotEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + token)
        }
        if (payload != null) {
            val data = payload.toByteArray(StandardCharsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(data.size)
            c.getOutputStream().use { os ->
                os.write(data)
            }
        }
        val status = c.responseCode
        val input: InputStream? = if (status >= 400) c.errorStream else c.inputStream
        val text = readAll(input)
        val json = MiniJson.parseObject(text)
        val code = if (json == null) -1L else MiniJson.lng(json, "code", -1L)
        if (json == null || code != 0L) {
            var msg = if (json == null) "" else MiniJson.str(json, "msg")
            if (msg.isEmpty()) {
                msg = "服务返回 HTTP " + status + (if (text.isEmpty()) "" else "：" + clip(text))
            }
            throw ApiException(msg)
        }
        Log.d(TAG, method + " " + path + " -> ok")
        return Resp(json)
    }

    @Throws(Exception::class)
    private fun readAll(input: InputStream?): String {
        if (input == null) return ""
        val bo = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            bo.write(buf, 0, n)
        }
        input.close()
        return bo.toString(StandardCharsets.UTF_8.name())
    }

    private fun clip(s: String): String {
        return if (s.length > 120) s.substring(0, 120) + "…" else s
    }

    @Throws(Exception::class)
    private fun enc(s: String?): String {
        return URLEncoder.encode(if (s == null) "" else s, "UTF-8")
    }

    /** 组装扁平请求体 */
    @JvmStatic
    fun toJson(m: Map<String, Any?>?): String {
        if (m == null) return "{}"
        val sb = StringBuilder("{")
        var first = true
        for (e in m.entries) {
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(escape(e.key)).append("\":")
            val v = e.value
            if (v is Number || v is Boolean) {
                sb.append(v)
            } else {
                sb.append('"').append(escape(v.toString())).append('"')
            }
        }
        return sb.append('}').toString()
    }

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (i in 0 until s.length) {
            val c = s[i]
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else ->
                    if (c < ' ') sb.append(String.format("\\u%04x", c.toInt()))
                    else sb.append(c)
            }
        }
        return sb.toString()
    }
}
