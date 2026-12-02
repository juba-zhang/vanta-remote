package com.vanta.remote.net

import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * 极简 JSON 解析器：账号服务返回的都是扁平对象/数组，够用即可。
 * 支持 object / array / string / number / true / false / null，不支持注释与 NaN。
 */
object MiniJson {

    @JvmStatic
    fun parse(text: String?): Any? {
        val p = Parser(if (text == null) "" else text)
        return p.parseAll()
    }

    /** 解析失败返回 null，调用方按「空响应」处理。 */
    @JvmStatic
    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String?): MutableMap<String, Any?>? {
        try {
            val v = parse(text)
            return if (v is Map<*, *>) v as MutableMap<String, Any?> else null
        } catch (_: Throwable) {
            return null
        }
    }

    @JvmStatic
    fun str(o: Map<String, Any?>?, key: String): String {
        if (o == null) return ""
        val v = o[key]
        return if (v == null) "" else v.toString()
    }

    @JvmStatic
    fun bool(o: Map<String, Any?>?, key: String): Boolean {
        if (o == null) return false
        val v = o[key]
        if (v is Boolean) return v
        return "true" == v.toString()
    }

    @JvmStatic
    fun num(o: Map<String, Any?>?, key: String, def: Int): Int {
        if (o == null) return def
        val v = o[key]
        if (v is Number) return v.toInt()
        try {
            return Integer.parseInt(v.toString())
        } catch (_: Throwable) {
            return def
        }
    }

    @JvmStatic
    fun lng(o: Map<String, Any?>?, key: String, def: Long): Long {
        if (o == null) return def
        val v = o[key]
        if (v is Number) return v.toLong()
        try {
            return java.lang.Long.parseLong(v.toString())
        } catch (_: Throwable) {
            return def
        }
    }

    @JvmStatic
    @Suppress("UNCHECKED_CAST")
    fun list(o: Map<String, Any?>?, key: String): MutableList<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        if (o == null) return out
        val v = o[key]
        if (v is List<*>) {
            for (e in v) {
                if (e is Map<*, *>) out.add(e as Map<String, Any?>)
            }
        }
        return out
    }

    /* ------------------------------ 内部 ------------------------------ */

    private class Parser(private val s: String) {

        private var pos = 0

        fun parseAll(): Any? {
            skipWs()
            val v = value()
            skipWs()
            return v
        }

        private fun value(): Any? {
            val c = peek()
            return when (c) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> {
                    expect("true")
                    true
                }
                'f' -> {
                    expect("false")
                    false
                }
                'n' -> {
                    expect("null")
                    null
                }
                else -> number()
            }
        }

        private fun obj(): MutableMap<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWs()
            if (peek() == '}') {
                pos++
                return m
            }
            while (true) {
                skipWs()
                val k = string()
                skipWs()
                pos++ // :
                skipWs()
                m[k] = value()
                skipWs()
                val c = s[pos++]
                if (c == '}') break
                if (c != ',') throw IllegalStateException("JSON 对象格式错误 @$pos")
            }
            return m
        }

        private fun array(): MutableList<Any?> {
            val a = ArrayList<Any?>()
            pos++ // [
            skipWs()
            if (peek() == ']') {
                pos++
                return a
            }
            while (true) {
                skipWs()
                a.add(value())
                skipWs()
                val c = s[pos++]
                if (c == ']') break
                if (c != ',') throw IllegalStateException("JSON 数组格式错误 @$pos")
            }
            return a
        }

        private fun string(): String {
            if (peek() != '"') throw IllegalStateException("期望字符串 @$pos")
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val e = s[pos++]
                    when (e) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000c')
                        'u' -> {
                            sb.append(Integer.parseInt(s.substring(pos, pos + 4), 16).toChar())
                            pos += 4
                        }
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(c)
                }
            }
            throw IllegalStateException("字符串没有闭合")
        }

        private fun number(): Any {
            val start = pos
            while (pos < s.length) {
                val c = s[pos]
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    pos++
                } else {
                    break
                }
            }
            val n = s.substring(start, pos)
            if (n.isEmpty()) throw IllegalStateException("非法数字 @$start")
            if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
                try {
                    return java.lang.Long.parseLong(n)
                } catch (_: NumberFormatException) {
                }
            }
            return java.lang.Double.parseDouble(n)
        }

        private fun peek(): Char {
            if (pos >= s.length) throw IllegalStateException("JSON 提前结束")
            return s[pos]
        }

        private fun skipWs() {
            while (pos < s.length) {
                val c = s[pos]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++
                else break
            }
        }

        private fun expect(word: String) {
            if (!s.startsWith(word, pos)) throw IllegalStateException("期望 " + word + " @" + pos)
            pos += word.length
        }
    }
}
