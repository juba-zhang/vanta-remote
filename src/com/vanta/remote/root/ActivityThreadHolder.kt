package com.vanta.remote.root

import android.content.Context

/**
 * 在 app_process 里拿到一个可用的 Context（DisplayManager / AudioManager 等系统服务需要）。
 *
 * 常规做法：反射调用 ActivityThread.systemMain() 造出「系统 ActivityThread」，
 * 再 getSystemContext()。scrcpy 等服务端程序也是这么干的。
 */
object ActivityThreadHolder {

    private var cached: Context? = null
    private var tried = false

    /**
     * app_process 的主线程默认没有 Looper，而 ActivityThread.systemMain() 需要它。
     * 在 main() 里先调这个，再让主线程跑 Looper.loop()，就是标准 Android 进程形态。
     */
    @JvmStatic
    fun prepareMainThread() {
        try {
            if (android.os.Looper.myLooper() == null) {
                android.os.Looper.prepareMainLooper()
            }
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 必须在「已经 prepareMainThread 的主线程」上调用一次：
     * systemMain() 会在当前线程建 Handler，子线程里调必然抛
     * "Can't create handler inside thread that has not called Looper.prepare()"。
     * 预热之后 Context 就被缓存，编码线程/文件线程都能直接用。
     */
    @JvmStatic
    fun warmUp() {
        val c = context()
        System.err.println("[ctx] warmUp -> " + (if (c == null) "失败（虚拟屏将不可用）" else "ok"))
    }

    @JvmStatic
    fun context(): Context? {
        if (cached != null) return cached
        if (tried) return cached
        tried = true
        // 先试目前线程已有的 ActivityThread（有时 app_process 已被初始化）
        try {
            val cls = Class.forName("android.app.ActivityThread")
            val current = cls.getDeclaredMethod("currentActivityThread")
            current.isAccessible = true
            val at = current.invoke(null)
            if (at != null) {
                cached = systemContextOf(cls, at)
                if (cached != null) return cached
            }
        } catch (ignored: Throwable) {
        }
        // 再自己造一个
        try {
            val cls = Class.forName("android.app.ActivityThread")
            val systemMain = cls.getDeclaredMethod("systemMain")
            systemMain.isAccessible = true
            val at = systemMain.invoke(null)
            if (at != null) cached = systemContextOf(cls, at)
            System.err.println("[ctx] systemMain -> " + (if (cached == null) "无 Context" else "ok"))
        } catch (t: Throwable) {
            System.err.println(
                "[ctx] systemMain 失败: " + t
                        + (if (t.cause != null) " / cause=" + t.cause else "")
            )
        }
        return cached
    }

    private fun systemContextOf(cls: Class<*>, at: Any): Context? {
        try {
            val m = cls.getDeclaredMethod("getSystemContext")
            m.isAccessible = true
            val ctx = m.invoke(at)
            return if (ctx is Context) ctx else null
        } catch (t: Throwable) {
            return null
        }
    }
}
