package com.vanta.remote.util

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 连接历史（控制端视角）：记住连过哪些设备，便于一键复用参数。
 *
 * 存储用 SharedPreferences + JSON 数组，最多 20 条，按最近使用时间倒序。
 * 同一设备（模式 + 地址 + 设备码相同）只保留一条，重复连接只更新计数与时间。
 */
object History {

    private const val PREF = "fy_history"
    private const val KEY = "entries"
    private const val MAX = 20

    const val MODE_LAN = "lan"
    const val MODE_RELAY = "relay"

    class Entry {
        var mode: String = MODE_LAN
        /** 局域网时为被控端 IP；中继时为中继地址 */
        var host: String = ""
        var port: Int = 0
        /** 中继模式的设备码 */
        var deviceCode: String = ""
        /** 中继模式是否使用 TLS */
        var tls: Boolean = true
        /** 握手拿到的设备名 */
        var deviceName: String = ""
        /** 上次使用的 PIN（会变，仅用于预填） */
        var pin: String = ""
        var lastAt: Long = 0
        var count: Int = 0

        fun key(): String =
            if (MODE_RELAY == mode) "r|$host|$port|$deviceCode" else "l|$host|$port"

        /** 主标题：设备名优先，其次地址 */
        fun title(): String {
            if (deviceName.isNotEmpty()) return deviceName
            return if (MODE_RELAY == mode) "设备码 $deviceCode" else host
        }

        /** 副标题：连接方式与地址 */
        fun subtitle(): String {
            if (MODE_RELAY == mode) {
                return "公网中继 · $host:$port · 设备码 $deviceCode" + if (tls) " · TLS" else ""
            }
            return "局域网 · $host:$port"
        }

        fun toJson(): JSONObject {
            val o = JSONObject()
            try {
                o.put("mode", mode)
                o.put("host", host)
                o.put("port", port)
                o.put("deviceCode", deviceCode)
                o.put("tls", tls)
                o.put("deviceName", deviceName)
                o.put("pin", pin)
                o.put("lastAt", lastAt)
                o.put("count", count)
            } catch (_: Exception) {
            }
            return o
        }

        companion object {
            @JvmStatic
            fun fromJson(o: JSONObject): Entry {
                val e = Entry()
                e.mode = o.optString("mode", MODE_LAN)
                e.host = o.optString("host", "")
                e.port = o.optInt("port", 0)
                e.deviceCode = o.optString("deviceCode", "")
                e.tls = o.optBoolean("tls", true)
                e.deviceName = o.optString("deviceName", "")
                e.pin = o.optString("pin", "")
                e.lastAt = o.optLong("lastAt", 0)
                e.count = o.optInt("count", 1)
                return e
            }
        }
    }

    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    @JvmStatic
    fun load(c: Context): MutableList<Entry> {
        val list = ArrayList<Entry>()
        val raw = prefs(c).getString(KEY, "") ?: return list
        if (raw.isEmpty()) return list
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                if (o != null) list.add(Entry.fromJson(o))
            }
        } catch (_: Throwable) {
        }
        list.sortWith(Comparator { a, b -> b.lastAt.compareTo(a.lastAt) })
        return list
    }

    private fun save(c: Context, list: MutableList<Entry>) {
        val arr = JSONArray()
        var i = 0
        while (i < list.size && i < MAX) {
            arr.put(list[i].toJson())
            i++
        }
        prefs(c).edit().putString(KEY, arr.toString()).apply()
    }

    /** 连接成功后记录（同设备只更新，不新增）。 */
    @JvmStatic
    fun remember(c: Context, entry: Entry) {
        if (entry.host.isEmpty()) return
        val list = load(c)
        val key = entry.key()
        val exist = list.firstOrNull { it.key() == key }
        val now = System.currentTimeMillis()
        if (exist != null) {
            list.remove(exist)
            entry.count = exist.count + 1
            if (entry.deviceName.isEmpty()) entry.deviceName = exist.deviceName
        } else {
            entry.count = 1
        }
        entry.lastAt = now
        list.add(0, entry)
        while (list.size > MAX) list.removeAt(list.size - 1)
        save(c, list)
    }

    @JvmStatic
    fun remove(c: Context, key: String) {
        val list = load(c)
        val target = list.firstOrNull { it.key() == key } ?: return
        list.remove(target)
        save(c, list)
    }

    @JvmStatic
    fun clear(c: Context) {
        prefs(c).edit().remove(KEY).apply()
    }

    /* ---------------- 时间格式化 ---------------- */

    private val HM = SimpleDateFormat("HH:mm", Locale.US)
    private val MD = SimpleDateFormat("MM-dd HH:mm", Locale.US)

    /** 时间文案（原 Java 里的 `when` 是 Kotlin 关键字，改名 whenText）。 */
    @JvmStatic
    fun whenText(millis: Long): String {
        if (millis <= 0) return ""
        val diff = System.currentTimeMillis() - millis
        if (diff < 60 * 1000L) return "刚刚"
        if (diff < 60 * 60 * 1000L) return "${diff / 60000} 分钟前"
        if (diff < 24 * 60 * 60 * 1000L) return "${diff / 3600000} 小时前"
        if (diff < 48 * 60 * 60 * 1000L) return "昨天 " + HM.format(Date(millis))
        return MD.format(Date(millis))
    }
}
