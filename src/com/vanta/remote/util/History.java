package com.vanta.remote.util;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 连接历史（控制端视角）：记住连过哪些设备，便于一键复用参数。
 *
 * 存储用 SharedPreferences + JSON 数组，最多 20 条，按最近使用时间倒序。
 * 同一设备（模式+地址+设备码相同）只保留一条，重复连接只更新计数与时间。
 */
public final class History {

    private static final String PREF = "fy_history";
    private static final String KEY = "entries";
    private static final int MAX = 20;

    public static final String MODE_LAN = "lan";
    public static final String MODE_RELAY = "relay";

    public static final class Entry {
        public String mode = MODE_LAN;
        /** 局域网时为被控端 IP；中继时为中继地址 */
        public String host = "";
        public int port;
        /** 中继模式的设备码 */
        public String deviceCode = "";
        /** 中继模式是否使用 TLS */
        public boolean tls = true;
        /** 握手拿到的设备名 */
        public String deviceName = "";
        /** 上次使用的 PIN（会变，仅用于预填） */
        public String pin = "";
        public long lastAt;
        public int count;

        public String key() {
            if (MODE_RELAY.equals(mode)) {
                return "r|" + host + "|" + port + "|" + deviceCode;
            }
            return "l|" + host + "|" + port;
        }

        /** 主标题：设备名优先，其次地址 */
        public String title() {
            if (deviceName != null && deviceName.length() > 0) return deviceName;
            return MODE_RELAY.equals(mode) ? ("设备码 " + deviceCode) : host;
        }

        /** 副标题：连接方式与地址 */
        public String subtitle() {
            if (MODE_RELAY.equals(mode)) {
                return "公网中继 · " + host + ":" + port + " · 设备码 " + deviceCode
                        + (tls ? " · TLS" : "");
            }
            return "局域网 · " + host + ":" + port;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("mode", mode);
                o.put("host", host);
                o.put("port", port);
                o.put("deviceCode", deviceCode);
                o.put("tls", tls);
                o.put("deviceName", deviceName);
                o.put("pin", pin);
                o.put("lastAt", lastAt);
                o.put("count", count);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Entry fromJson(JSONObject o) {
            Entry e = new Entry();
            e.mode = o.optString("mode", MODE_LAN);
            e.host = o.optString("host", "");
            e.port = o.optInt("port", 0);
            e.deviceCode = o.optString("deviceCode", "");
            e.tls = o.optBoolean("tls", true);
            e.deviceName = o.optString("deviceName", "");
            e.pin = o.optString("pin", "");
            e.lastAt = o.optLong("lastAt", 0);
            e.count = o.optInt("count", 1);
            return e;
        }
    }

    private History() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Entry> load(Context c) {
        List<Entry> list = new ArrayList<Entry>();
        String raw = prefs(c).getString(KEY, "");
        if (raw == null || raw.length() == 0) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) list.add(Entry.fromJson(o));
            }
        } catch (Throwable ignored) {
        }
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.lastAt, a.lastAt);
            }
        });
        return list;
    }

    private static void save(Context c, List<Entry> list) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.size() && i < MAX; i++) {
            arr.put(list.get(i).toJson());
        }
        prefs(c).edit().putString(KEY, arr.toString()).apply();
    }

    /** 连接成功后记录（同设备只更新，不新增）。 */
    public static void remember(Context c, Entry entry) {
        if (entry == null || entry.host == null || entry.host.length() == 0) return;
        List<Entry> list = load(c);
        String key = entry.key();
        Entry exist = null;
        for (Entry e : list) {
            if (e.key().equals(key)) {
                exist = e;
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (exist != null) {
            list.remove(exist);
            entry.count = exist.count + 1;
            if ((entry.deviceName == null || entry.deviceName.length() == 0)) {
                entry.deviceName = exist.deviceName;
            }
        } else {
            entry.count = 1;
        }
        entry.lastAt = now;
        list.add(0, entry);
        while (list.size() > MAX) list.remove(list.size() - 1);
        save(c, list);
    }

    public static void remove(Context c, String key) {
        List<Entry> list = load(c);
        Entry target = null;
        for (Entry e : list) {
            if (e.key().equals(key)) {
                target = e;
                break;
            }
        }
        if (target != null) {
            list.remove(target);
            save(c, list);
        }
    }

    public static void clear(Context c) {
        prefs(c).edit().remove(KEY).apply();
    }

    /* ---------------- 时间格式化 ---------------- */

    private static final SimpleDateFormat HM = new SimpleDateFormat("HH:mm", Locale.US);
    private static final SimpleDateFormat MD = new SimpleDateFormat("MM-dd HH:mm", Locale.US);

    public static String when(long millis) {
        if (millis <= 0) return "";
        long diff = System.currentTimeMillis() - millis;
        if (diff < 60 * 1000L) return "刚刚";
        if (diff < 60 * 60 * 1000L) return (diff / 60000) + " 分钟前";
        if (diff < 24 * 60 * 60 * 1000L) return (diff / 3600000) + " 小时前";
        if (diff < 48 * 60 * 60 * 1000L) return "昨天 " + HM.format(new Date(millis));
        return MD.format(new Date(millis));
    }
}
