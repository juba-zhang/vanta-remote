package com.vanta.remote.util;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 被控端「最近接收的文件」记录。 */
public final class FileHistory {

    private static final String PREF = "fy_file_history";
    private static final String KEY = "files";
    private static final int MAX = 20;

    public static final class Entry {
        public String name = "";
        public String path = "";
        public long size;
        public long at;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name);
                o.put("path", path);
                o.put("size", size);
                o.put("at", at);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Entry fromJson(JSONObject o) {
            Entry e = new Entry();
            e.name = o.optString("name", "");
            e.path = o.optString("path", "");
            e.size = o.optLong("size", 0);
            e.at = o.optLong("at", 0);
            return e;
        }

        public String sizeText() {
            if (size < 1024) return size + " B";
            if (size < 1024 * 1024) return (size / 1024) + " KB";
            return String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0);
        }
    }

    private FileHistory() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static void add(Context c, String name, String path, long size) {
        List<Entry> list = load(c);
        Entry e = new Entry();
        e.name = name;
        e.path = path;
        e.size = size;
        e.at = System.currentTimeMillis();
        list.add(0, e);
        while (list.size() > MAX) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        for (Entry x : list) arr.put(x.toJson());
        prefs(c).edit().putString(KEY, arr.toString()).apply();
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
        Collections.sort(list, new java.util.Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.at, a.at);
            }
        });
        return list;
    }

    public static void clear(Context c) {
        prefs(c).edit().remove(KEY).apply();
    }
}
