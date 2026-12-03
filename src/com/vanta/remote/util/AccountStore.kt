package com.vanta.remote.util

import android.content.Context
import android.content.SharedPreferences
import com.vanta.remote.net.AccountClient

/**
 * 账号本地状态：token、uid、用户名、换取时间、本机 device_id、最近一次上报拿到的 verify_code。
 *
 * 服务地址是常量（AccountClient.API_BASE），不再存本地；token 有效期 7 天，本地按
 * issuedAt + TOKEN_TTL_MS 判断，过期就当未登录。
 */
object AccountStore {

    private const val PREF = "vanta_account"

    class Snapshot {
        var token: String = ""
        var uid: String = ""
        var username: String = ""

        /** 换取 token 的时间（毫秒） */
        var issuedAt: Long = 0

        /** 本机设备标识（首次生成后固定） */
        var deviceId: String = ""

        /** 最近一次上报拿到的 6 位验证码 */
        var verifyCode: String = ""

        fun loggedIn(): Boolean =
            token.isNotEmpty() && username.isNotEmpty() && !expired()

        fun expired(): Boolean {
            if (issuedAt <= 0) return true
            return System.currentTimeMillis() - issuedAt > AccountClient.TOKEN_TTL_MS
        }

        /** 剩余有效期（秒） */
        fun remainSecs(): Long {
            val used = System.currentTimeMillis() - issuedAt
            val left = AccountClient.TOKEN_TTL_MS - used
            return if (left > 0) left / 1000 else 0
        }

        fun displayName(): String = username
    }

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /**
     * 按 key 取字符串。故意不用 [SharedPreferences.getString]：
     * 老版本（或别的写入方）可能把同一个 key 存成了 Long/Int，getString 会抛
     * `ClassCastException: java.lang.Long cannot be cast to java.lang.String`
     * 直接把 Activity 崩掉（一加 Ace 5 / Android 16 上真实发生过）。
     */
    private fun str(p: SharedPreferences, key: String): String {
        val v = p.all[key] ?: return ""
        return if (v is String) v else v.toString()
    }

    /** 按 key 取 long，兼容被存成 String 的情况。 */
    private fun lng(p: SharedPreferences, key: String): Long {
        val v = p.all[key] ?: return 0L
        return when (v) {
            is Long -> v
            is Int -> v.toLong()
            is String -> v.toLongOrNull() ?: 0L
            else -> 0L
        }
    }

    @JvmStatic
    fun load(c: Context): Snapshot {
        val p = prefs(c)
        val s = Snapshot()
        s.token = str(p, "token")
        s.uid = str(p, "uid")
        s.username = str(p, "username")
        s.issuedAt = lng(p, "issuedAt")
        s.deviceId = str(p, "deviceId")
        s.verifyCode = str(p, "verifyCode")
        healTypes(c, p, s)
        return s
    }

    /** 把历史遗留的错误类型就地改成正确类型，避免下次再炸。 */
    private fun healTypes(c: Context, p: SharedPreferences, s: Snapshot) {
        val all = p.all
        val bad = ArrayList<String>()
        for (k in arrayOf("token", "uid", "username", "deviceId", "verifyCode")) {
            val v = all[k]
            if (v != null && v !is String) bad.add(k)
        }
        val ia = all["issuedAt"]
        if (ia != null && ia !is Long) bad.add("issuedAt")
        if (bad.isEmpty()) return
        android.util.Log.w("VANTA", "账号本地缓存类型异常，已修正：" + bad)
        save(c, s)
    }

    @JvmStatic
    fun save(c: Context, s: Snapshot) {
        prefs(c).edit()
            .putString("token", s.token)
            .putString("uid", s.uid)
            .putString("username", s.username)
            .putLong("issuedAt", s.issuedAt)
            .putString("deviceId", s.deviceId)
            .putString("verifyCode", s.verifyCode)
            .apply()
    }

    /** 登录/注册成功后落盘（保留本机 device_id 与验证码）。 */
    @JvmStatic
    fun saveLogin(c: Context, token: String, uid: String?, username: String) {
        val s = load(c)
        s.token = token
        s.uid = uid ?: ""
        s.username = username
        s.issuedAt = System.currentTimeMillis()
        save(c, s)
    }

    /** 本机设备标识：没有就生成一个（16 位十六进制）并落盘。 */
    @JvmStatic
    fun ensureDeviceId(c: Context): String {
        val s = load(c)
        if (s.deviceId.isNotEmpty()) return s.deviceId
        val id = genDeviceId()
        s.deviceId = id
        save(c, s)
        return id
    }

    private fun genDeviceId(): String {
        val seed = StringBuilder()
        seed.append(android.os.Build.MODEL ?: "android")
        seed.append('|').append(android.os.Build.DEVICE)
        seed.append('|').append(android.os.Build.VERSION.RELEASE)
        seed.append('|').append(android.os.Build.FINGERPRINT ?: "")
        seed.append('|').append(System.currentTimeMillis())
        seed.append('|').append((Math.random() * 100000).toInt())

        val bytes = seed.toString().toByteArray()
        // 与 Java 版逐位一致：0xcbf29ce484222325 / 0x100000001b3 / 0x9e3779b97f4a7c15 / 0xbf58476d1ce4e5b9
        var h1 = -3750763034362895579L
        for (b in bytes) {
            h1 = h1 xor (b.toLong() and 0xff)
            h1 *= 1099511628211L
        }
        var h2 = -7046029254386353131L
        for (b in bytes) {
            h2 = h2 xor (b.toLong() and 0xff)
            h2 *= -4658895280553007687L
            h2 = h2 xor (h2 ushr 29)
        }
        return String.format("%016x%08x", h1, (h2 ushr 32).toInt())
    }

    /** 上报成功后保存验证码 */
    @JvmStatic
    fun saveVerifyCode(c: Context, code: String?) {
        val s = load(c)
        s.verifyCode = code ?: ""
        save(c, s)
    }

    @JvmStatic
    fun clear(c: Context) {
        val deviceId = load(c).deviceId
        prefs(c).edit().clear().apply()
        if (deviceId.isNotEmpty()) {
            val s = Snapshot()
            s.deviceId = deviceId
            save(c, s)
        }
    }
}
