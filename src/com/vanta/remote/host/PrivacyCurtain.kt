package com.vanta.remote.host

import android.content.Context

import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 隐私黑屏：把物理屏幕亮度压到 0，画面仍在采集/传输。
 *
 * 只改系统亮度设置（settings system screen_brightness），不加遮罩、不锁屏，
 * 所以抓屏 / 编码 / 注入都不受影响；关闭时恢复进入黑屏前的亮度。
 * 需要 root：与注入、抓屏共用 RootShell 常驻 su。
 */
object PrivacyCurtain {

    private const val TAG = "FYHost"
    /** 原亮度读不到（root 未授权 / 设置项为空）时的兜底值 */
    private const val FALLBACK_BRIGHTNESS = 128
    private const val ROOT_TIMEOUT_MS = 5000

    /** 是否处于黑屏状态（进程内单例） */
    private var applied: Boolean = false
    /** 进入黑屏前的亮度，-1 表示未记录 */
    private var savedBrightness: Int = -1
    /** 进入黑屏前的自动亮度开关，-1 表示未记录 */
    private var savedBrightnessMode: Int = -1

    /** 开 / 关隐私黑屏。失败只记日志，不抛异常。 */
    @JvmStatic
    @Synchronized
    fun set(ctx: Context, on: Boolean) {
        if (on) {
            apply(ctx)
        } else {
            restore(ctx)
        }
    }

    /** 当前是否处于黑屏状态（用于给控制端回执真实结果）。 */
    @JvmStatic
    @Synchronized
    fun isApplied(): Boolean {
        return applied
    }

    private fun apply(ctx: Context) {
        try {
            if (!applied) {
                val cur = readBrightness()
                if (cur <= 0) {
                    savedBrightness = FALLBACK_BRIGHTNESS
                    HostCore.log("隐私黑屏：读取原亮度失败或为 0，使用兜底亮度 " + FALLBACK_BRIGHTNESS)
                } else {
                    savedBrightness = cur
                    HostCore.log("隐私黑屏：已记录原亮度 " + savedBrightness)
                }
                savedBrightnessMode = readBrightnessMode()
                applied = true
            }
            val now = writeBrightness(0)
            android.util.Log.i(TAG, "隐私黑屏开启，原亮度=" + savedBrightness + " 当前亮度=" + now)
            if (now == 0) {
                HostCore.log("隐私黑屏已开启（屏幕亮度 0，画面仍在传输）")
            } else {
                HostCore.log("隐私黑屏开启失败：无法写入屏幕亮度（root 不可用？）")
            }
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "隐私黑屏开启异常", t)
            HostCore.log("隐私黑屏开启异常: " + t)
        }
    }

    /** 恢复进入黑屏前的亮度；重复调用无副作用。 */
    @JvmStatic
    @Synchronized
    fun restore(ctx: Context) {
        if (!applied) return
        val target = if (savedBrightness > 0) savedBrightness else FALLBACK_BRIGHTNESS
        try {
            val now = writeBrightness(target)
            if (now == target) {
                if (savedBrightnessMode >= 0) {
                    root("settings put system screen_brightness_mode " + savedBrightnessMode)
                }
                applied = false
                savedBrightness = -1
                savedBrightnessMode = -1
                android.util.Log.i(TAG, "隐私黑屏已关闭，亮度恢复到 " + target)
                HostCore.log("隐私黑屏已关闭，屏幕亮度恢复到 " + target)
            } else {
                android.util.Log.w(TAG, "隐私黑屏关闭失败：期望 " + target + " 实际 " + now)
                HostCore.log("隐私黑屏关闭失败，亮度未能恢复（root 不可用？）")
            }
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "隐私黑屏关闭异常", t)
            HostCore.log("隐私黑屏关闭异常: " + t)
        }
    }

    private fun readBrightness(): Int {
        val out = root("settings get system screen_brightness")
        return lastInt(out)
    }

    private fun readBrightnessMode(): Int {
        val out = root("settings get system screen_brightness_mode")
        val v = lastInt(out)
        return if (v == 0 || v == 1) v else -1
    }

    /**
     * 写亮度并回读校验，返回回读值；失败返回 -1。
     * 顺手把自动亮度关掉，否则部分机型（MIUI）会立刻用环境光覆盖手动亮度。
     */
    private fun writeBrightness(value: Int): Int {
        root("settings put system screen_brightness_mode 0")
        root("settings put system screen_brightness " + value)
        return readBrightness()
    }

    private fun lastInt(s: String?): Int {
        if (s == null) return -1
        var result = -1
        val sb = StringBuilder()
        for (i in 0 until s.length) {
            val c = s[i]
            if (c >= '0' && c <= '9') {
                sb.append(c)
            } else if (sb.length > 0) {
                result = parseInt(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.length > 0) result = parseInt(sb.toString())
        return result
    }

    private fun parseInt(s: String): Int {
        try {
            val v = s.toLong()
            return if (v > Int.MAX_VALUE) Int.MAX_VALUE else v.toInt()
        } catch (_: Throwable) {
            return -1
        }
    }

    /** 先走常驻 RootShell；失败再退回一次性 su -c。 */
    private fun root(cmd: String): String {
        try {
            return RootShell.get().run(cmd, ROOT_TIMEOUT_MS)
        } catch (e: Throwable) {
            android.util.Log.w(TAG, "RootShell 执行失败，改用 su -c: " + cmd + " : " + e)
        }
        return rootOnce(cmd)
    }

    private fun rootOnce(cmd: String): String {
        var p: Process? = null
        try {
            val started = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            p = started
            val sb = StringBuilder()
            val r = BufferedReader(InputStreamReader(started.inputStream))
            val deadline = System.currentTimeMillis() + ROOT_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (r.ready()) {
                    val line = r.readLine() ?: break
                    sb.append(line).append('\n')
                } else {
                    if (!started.isAlive && !r.ready()) break
                    Thread.sleep(20)
                }
            }
            return sb.toString()
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "su -c 执行失败: " + cmd + " : " + t)
            return ""
        } finally {
            try {
                p?.destroy()
            } catch (_: Throwable) {
            }
        }
    }
}
