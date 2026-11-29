package com.vanta.remote.root;

import android.content.Context;

import java.lang.reflect.Method;

/**
 * 在 app_process 里拿到一个可用的 Context（DisplayManager / AudioManager 等系统服务需要）。
 *
 * 常规做法：反射调用 ActivityThread.systemMain() 造出「系统 ActivityThread」，
 * 再 getSystemContext()。scrcpy 等服务端程序也是这么干的。
 */
public final class ActivityThreadHolder {

    private static Context cached;
    private static boolean tried;

    private ActivityThreadHolder() {
    }

    /**
     * app_process 的主线程默认没有 Looper，而 ActivityThread.systemMain() 需要它。
     * 在 main() 里先调这个，再让主线程跑 Looper.loop()，就是标准 Android 进程形态。
     */
    public static void prepareMainThread() {
        try {
            if (android.os.Looper.myLooper() == null) {
                android.os.Looper.prepareMainLooper();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 必须在「已经 prepareMainThread 的主线程」上调用一次：
     * systemMain() 会在当前线程建 Handler，子线程里调必然抛
     * "Can't create handler inside thread that has not called Looper.prepare()"。
     * 预热之后 Context 就被缓存，编码线程/文件线程都能直接用。
     */
    public static void warmUp() {
        Context c = context();
        System.err.println("[ctx] warmUp -> " + (c == null ? "失败（虚拟屏将不可用）" : "ok"));
    }

    public static Context context() {
        if (cached != null) return cached;
        if (tried) return cached;
        tried = true;
        // 先试目前线程已有的 ActivityThread（有时 app_process 已被初始化）
        try {
            Class<?> cls = Class.forName("android.app.ActivityThread");
            Method current = cls.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object at = current.invoke(null);
            if (at != null) {
                cached = systemContextOf(cls, at);
                if (cached != null) return cached;
            }
        } catch (Throwable ignored) {
        }
        // 再自己造一个
        try {
            Class<?> cls = Class.forName("android.app.ActivityThread");
            Method systemMain = cls.getDeclaredMethod("systemMain");
            systemMain.setAccessible(true);
            Object at = systemMain.invoke(null);
            if (at != null) cached = systemContextOf(cls, at);
            System.err.println("[ctx] systemMain -> " + (cached == null ? "无 Context" : "ok"));
        } catch (Throwable t) {
            System.err.println("[ctx] systemMain 失败: " + t
                    + (t.getCause() != null ? " / cause=" + t.getCause() : ""));
        }
        return cached;
    }

    private static Context systemContextOf(Class<?> cls, Object at) {
        try {
            Method m = cls.getDeclaredMethod("getSystemContext");
            m.setAccessible(true);
            Object ctx = m.invoke(at);
            return ctx instanceof Context ? (Context) ctx : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
