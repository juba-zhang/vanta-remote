package com.vanta.remote.util;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.util.DisplayMetrics;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 杂项工具：本机 IP、设备名、dp 换算。 */
public final class Util {

    private Util() {
    }

    /** 本机 IPv4 地址列表，Wi-Fi/有线优先。 */
    public static List<String> localIps() {
        List<String> wifi = new ArrayList<String>();
        List<String> other = new ArrayList<String>();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName() == null ? "" : nif.getName();
                boolean isWifi = name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth");
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    if (ip == null || ip.startsWith("127.")) continue;
                    if (isWifi) wifi.add(ip);
                    else other.add(ip);
                }
            }
        } catch (Throwable ignored) {
        }
        List<String> out = new ArrayList<String>(wifi);
        out.addAll(other);
        return out;
    }

    public static String primaryIp() {
        List<String> ips = localIps();
        return ips.isEmpty() ? "（无局域网地址）" : ips.get(0);
    }

    public static String wifiIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    return ((ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF));
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static String deviceName() {
        String model = Build.MODEL == null ? "Android" : Build.MODEL;
        String brand = Build.BRAND == null ? "" : Build.BRAND;
        if (brand.length() > 0 && !model.toLowerCase().startsWith(brand.toLowerCase())) {
            return brand + " " + model;
        }
        return model;
    }

    public static int apiLevel() {
        return Build.VERSION.SDK_INT;
    }

    public static int dp(Context ctx, float dp) {
        DisplayMetrics m = ctx.getResources().getDisplayMetrics();
        return Math.round(dp * m.density);
    }

    public static String humanBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0);
    }

    /** 生成 n 位数字 PIN。 */
    public static String randomPin(int n) {
        StringBuilder sb = new StringBuilder(n);
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < n; i++) sb.append(r.nextInt(10));
        return sb.toString();
    }
}
