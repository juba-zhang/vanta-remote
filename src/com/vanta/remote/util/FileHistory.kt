package com.vanta.remote.util

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 被控端「最近接收的文件」记录。 */
object FileHistory {

    private const val PREF = "fy_file_history"
    private const val KEY = "files"
    private const val MAX = 20

    class Entry {
        var name: String = ""
        var path: String = ""
        var size: Long = 0
        var at: Long = 0

        fun toJson(): JSONObject {
            val o = JSONObject()
            try {
                o.put("name", name)
                o.put("path", path)
                o.put("size", size)
                o.put("at", at)
            } catch (_: Exception) {
            }
            return o
        }

        fun sizeText(): String = when {
            size < 1024 -> "$size B"
            size < 1024 * 1024 -> "${size / 1024} KB"
            else -> String.format(Locale.US, "%.1f MB", size / 1048576.0)
        }

        companion object {
            @JvmStatic
            fun fromJson(o: JSONObject): Entry {
                val e = Entry()
                e.name = o.optString("name", "")
                e.path = o.optString("path", "")
                e.size = o.optLong("size", 0)
                e.at = o.optLong("at", 0)
                return e
            }
        }
    }

    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    @JvmStatic
    fun add(c: Context, name: String?, path: String?, size: Long) {
        val list = load(c)
        val e = Entry()
        e.name = name ?: ""
        e.path = path ?: ""
        e.size = size
        e.at = System.currentTimeMillis()
        list.add(0, e)
        while (list.size > MAX) list.removeAt(list.size - 1)
        val arr = JSONArray()
        for (x in list) arr.put(x.toJson())
        prefs(c).edit().putString(KEY, arr.toString()).apply()
    }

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
        list.sortWith(Comparator { a, b -> b.at.compareTo(a.at) })
        return list
    }

    @JvmStatic
    fun clear(c: Context) {
        prefs(c).edit().remove(KEY).apply()
    }
}
