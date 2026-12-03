package com.vanta.remote.util

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.Locale

/** 杂项工具：本机 IP、设备名、dp 换算。 */
object Util {

    /** 本机 IPv4 地址列表，Wi-Fi / 有线优先。 */
    @JvmStatic
    fun localIps(): List<String> {
        val wifi = ArrayList<String>()
        val other = ArrayList<String>()
        try {
            for (nif in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name ?: ""
                val isWifi = name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth")
                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("127.")) continue
                    if (isWifi) wifi.add(ip) else other.add(ip)
                }
            }
        } catch (_: Throwable) {
        }
        val out = ArrayList<String>(wifi)
        out.addAll(other)
        return out
    }

    @JvmStatic
    fun primaryIp(): String {
        val ips = localIps()
        return if (ips.isEmpty()) "（无局域网地址）" else ips[0]
    }

    /** 是否是私网 IPv4（10/8、172.16-31/12、192.168/16）。 */
    @JvmStatic
    fun isPrivateIpv4(ip: String): Boolean {
        val p = ip.split(".")
        if (p.size != 4) return false
        val a: Int
        val b: Int
        try {
            a = Integer.parseInt(p[0])
            b = Integer.parseInt(p[1])
        } catch (e: Throwable) {
            return false
        }
        if (a == 10) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        return false
    }

    /** 本机所有私网 IPv4，去重后逗号拼接（上报给账号服务，供控制端探活）。 */
    @JvmStatic
    fun privateIpsCsv(): String {
        val seen = LinkedHashSet<String>()
        for (ip in localIps()) {
            if (isPrivateIpv4(ip)) seen.add(ip)
        }
        val sb = StringBuilder()
        for (ip in seen) {
            if (sb.length > 0) sb.append(',')
            sb.append(ip)
        }
        return sb.toString()
    }

    @JvmStatic
    fun wifiIp(ctx: Context): String? {
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val ip = wm.connectionInfo.ipAddress
                if (ip != 0) {
                    return "${ip and 0xFF}.${(ip shr 8) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 24) and 0xFF}"
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    @JvmStatic
    fun deviceName(): String {
        val model = Build.MODEL ?: "Android"
        val brand = Build.BRAND ?: ""
        return if (brand.isNotEmpty() && !model.lowercase().startsWith(brand.lowercase())) {
            "$brand $model"
        } else {
            model
        }
    }

    @JvmStatic
    fun apiLevel(): Int = Build.VERSION.SDK_INT

    @JvmStatic
    fun dp(ctx: Context, dp: Float): Int {
        val m = ctx.resources.displayMetrics
        return Math.round(dp * m.density)
    }

    @JvmStatic
    fun humanBytes(b: Long): String {
        if (b < 1024) return "$b B"
        if (b < 1024 * 1024) return "${b / 1024} KB"
        return String.format(Locale.US, "%.1f MB", b / 1048576.0)
    }

    /** 生成 n 位数字 PIN。 */
    @JvmStatic
    fun randomPin(n: Int): String {
        val sb = StringBuilder(n)
        val r = java.util.Random()
        for (i in 0 until n) sb.append(r.nextInt(10))
        return sb.toString()
    }
}
