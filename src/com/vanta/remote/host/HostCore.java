package com.vanta.remote.host;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** 被控端运行态，供 Service 与 Activity 共享（单进程内）。 */
public final class HostCore {

    public static final int DEFAULT_PORT = 8899;

    public interface Listener {
        void onHostStateChanged();
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final List<String> LOGS = new ArrayList<String>();
    private static final int MAX_LOGS = 80;
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    public static volatile boolean running;
    public static volatile String pin = "";
    public static volatile int port = DEFAULT_PORT;
    public static volatile boolean clientConnected;
    public static volatile String clientInfo = "";
    public static volatile String lastError = "";
    public static volatile int statFps;
    public static volatile int statKbps;
    /** 中继模式下的设备码 */
    public static volatile String deviceCode = "";
    /** 一次性设备码：每次连接成功后自动换新码（中继模式） */
    public static volatile boolean oneTimeCode = true;
    /** 初始码率（控制端可在会话中调整） */
    public static volatile int bitrate = 8000000;
    /** 画面编码格式：Proto.CODEC_AVC(0) / CODEC_HEVC(1)，走根代理才支持 H.265 */
    public static volatile int codec = com.vanta.remote.net.Proto.CODEC_AVC;
    /** 是否允许把系统声音转给控制端（被控端开关，默认允许） */
    public static volatile boolean audioEnabled = true;
    /** 一上来就用 JPEG 帧模式（给 PC 客户端用，可在会话中被对端切换） */
    public static volatile boolean jpegOnly = false;
    /** JPEG 质量 20–95 */
    public static volatile int jpegQuality = 60;
    /** JPEG 帧率上限 */
    public static volatile int jpegFps = 12;
    /** PIN 有效期到期时间戳（0 表示不限制） */
    public static volatile long pinExpiresAt;
    /** 自定义 PIN 到期后进入「停止接受新连接」状态 */
    public static volatile boolean pinExpired;
    /** 当前 PIN 有效期设置（分钟，0=永久） */
    public static volatile int pinTtlMin;

    private HostCore() {
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static void log(String msg) {
        android.util.Log.i("FYHost", msg);
        String line = TIME.format(new Date()) + "  " + msg;
        synchronized (LOGS) {
            LOGS.add(line);
            while (LOGS.size() > MAX_LOGS) LOGS.remove(0);
        }
        notifyChanged();
    }

    public static String logText() {
        synchronized (LOGS) {
            StringBuilder sb = new StringBuilder();
            for (String s : LOGS) sb.append(s).append('\n');
            return sb.toString();
        }
    }

    public static void clearLogs() {
        synchronized (LOGS) {
            LOGS.clear();
        }
    }

    /**
     * 生成并启用新的中继设备码（一次性设备码轮换 / 手动刷新）。
     * 返回新码，同时写回 SharedPreferences 供下次启动沿用。
     */
    public static String rotateDeviceCode(android.content.Context ctx) {
        String code = com.vanta.remote.util.Util.randomPin(6);
        deviceCode = code;
        if (ctx != null) {
            ctx.getSharedPreferences("fy", android.content.Context.MODE_PRIVATE)
                    .edit().putString("device_code", code).apply();
        }
        log("设备码已更新: " + code + (oneTimeCode ? "（一次性设备码）" : ""));
        notifyChanged();
        return code;
    }

    public static void notifyChanged() {        for (Listener l : LISTENERS) {
            try {
                l.onHostStateChanged();
            } catch (Throwable ignored) {
            }
        }
    }
}
