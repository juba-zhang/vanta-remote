package com.vanta.remote.test;

import java.lang.reflect.Method;

/**
 * 反射探针：把本机 SurfaceControl 里和「显示器」相关的方法签名都打出来。
 * 用来确定虚拟屏采集该用哪个隐藏 API（不同 Android 版本签名差别很大）。
 *
 * 用法（root）：app_process /system/bin com.vanta.remote.test.DumpApi
 */
public final class DumpApi {

    public static void main(String[] args) {
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            System.out.println("== android.view.SurfaceControl 静态方法 ==");
            for (Method m : sc.getDeclaredMethods()) {
                String n = m.getName().toLowerCase();
                if (n.contains("display") || n.contains("transaction")) {
                    System.out.println("  " + m);
                }
            }
        } catch (Throwable t) {
            System.out.println("SurfaceControl 读取失败: " + t);
        }
        try {
            Class<?> txn = Class.forName("android.view.SurfaceControl$Transaction");
            System.out.println("== SurfaceControl.Transaction 方法 ==");
            for (Method m : txn.getDeclaredMethods()) {
                if (m.getName().toLowerCase().contains("display")) {
                    System.out.println("  " + m);
                }
            }
        } catch (Throwable t) {
            System.out.println("Transaction 读取失败: " + t);
        }
        try {
            Class<?> dm = Class.forName("android.hardware.display.DisplayManagerGlobal");
            System.out.println("== DisplayManagerGlobal 方法 ==");
            for (Method m : dm.getDeclaredMethods()) {
                if (m.getName().toLowerCase().contains("virtual")) {
                    System.out.println("  " + m);
                }
            }
        } catch (Throwable t) {
            System.out.println("DisplayManagerGlobal 读取失败: " + t);
        }
        try {
            Class<?> dm = Class.forName("android.hardware.display.DisplayManager");
            System.out.println("== DisplayManager public 方法 ==");
            for (Method m : dm.getMethods()) {
                if (m.getName().toLowerCase().contains("virtual")) {
                    System.out.println("  " + m);
                }
            }
        } catch (Throwable t) {
            System.out.println("DisplayManager 读取失败: " + t);
        }
    }
}
