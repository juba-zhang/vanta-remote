package com.vanta.remote.net;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号服务客户端（对接服务端统一接口）。
 *
 * 约定：
 *   - 服务地址固定为常量 API_BASE（界面里不再让用户填）
 *   - 响应统一 {"code":0,"msg":"ok",...}，code != 0 即失败
 *   - 鉴权头 Authorization: Bearer <token>，token 有效期 7 天
 *   - 全部同步阻塞，必须放在后台线程里调用
 */
public final class AccountClient {

    /** 账号服务地址（换域名只改这一行） */
    /**
     * 账号服务地址：局域网优先，不可达再走 ZeroTier（手机不在家里局域网时用第二个）。
     * 顺序不能反：局域网延迟低，ZeroTier 要过打洞。
     */
    public static final String[] API_BASES = {
            "http://192.168.1.1:9100",
            "http://10.133.122.188:9100"
    };

    /** 当前生效地址（最近一次成功的那个），界面显示用 */
    public static volatile String API_BASE = API_BASES[0];

    /** token 有效期 7 天（毫秒） */
    public static final long TOKEN_TTL_MS = 7L * 24 * 3600 * 1000;

    private static final String TAG = "vanta-acct";
    private static final int TIMEOUT_CONNECT = 5000;
    private static final int TIMEOUT_READ = 15000;

    public static final class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }

    /** 一次调用的结果（已校验 code == 0） */
    public static final class Resp {
        public final Map<String, Object> json;

        Resp(Map<String, Object> json) {
            this.json = json;
        }

        public String str(String key) {
            return MiniJson.str(json, key);
        }

        public long lng(String key, long def) {
            return MiniJson.lng(json, key, def);
        }

        /** 取 user.uid（服务端是 9 位十六进制字符串），兼容老版本顶层数字 uid */
        public String uid() {
            Object user = json.get("user");
            if (user instanceof Map) {
                String v = MiniJson.str((Map<String, Object>) user, "uid");
                if (v != null && v.length() > 0) {
                    return v;
                }
            }
            String top = MiniJson.str(json, "uid");
            return top == null ? "" : top;
        }
    }

    public static final class Device {
        public String deviceId = "";
        public String name = "";
        public String os = "";
        public String verifyCode = "";
        public boolean online;
    }

    public static final class Report {
        public String verifyCode = "";
        public int heartbeat = 25;
    }

    private AccountClient() {
    }

    /* ------------------------------ 账号 ------------------------------ */

    public static Resp register(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        return post("/api/register", body, null);
    }

    public static Resp login(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        return post("/api/login", body, null);
    }

    /* ------------------------------ 设备 ------------------------------ */

    /** 被控端上报：拿 6 位 verify_code + 心跳间隔（上限 25 秒） */
    public static Report reportDevice(String token, String deviceId, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("device_id", deviceId);
        body.put("name", name);
        body.put("os", "android-" + android.os.Build.VERSION.RELEASE);
        Resp r = post("/api/device/report", body, token);
        Report out = new Report();
        out.verifyCode = r.str("verify_code");
        if (out.verifyCode == null || out.verifyCode.length() == 0) {
            throw new ApiException("上报成功但没拿到 verify_code");
        }
        int hb = (int) r.lng("heartbeat", 0);
        out.heartbeat = hb > 0 ? Math.min(hb, 25) : 25;
        return out;
    }

    public static List<Device> devices(String token) throws Exception {
        Resp r = get("/api/devices", token);
        List<Device> out = new ArrayList<>();
        List<Map<String, Object>> arr = MiniJson.list(r.json, "devices");
        for (Map<String, Object> m : arr) {
            Device d = new Device();
            d.deviceId = MiniJson.str(m, "device_id");
            d.name = MiniJson.str(m, "name");
            d.os = MiniJson.str(m, "os");
            d.verifyCode = MiniJson.str(m, "verify_code");
            d.online = MiniJson.bool(m, "online");
            out.add(d);
        }
        return out;
    }

    /** 连接前校验；同账号免 code（传空串） */
    public static void lookup(String token, String deviceId, String code) throws Exception {
        String q = "?device_id=" + enc(deviceId) + "&code=" + enc(code == null ? "" : code);
        get("/api/device/lookup" + q, token);
    }

    public static void rename(String token, String deviceId, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("device_id", deviceId);
        body.put("name", name);
        post("/api/device/rename", body, token);
    }

    public static void delete(String token, String deviceId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("device_id", deviceId);
        post("/api/device/delete", body, token);
    }

    /* ------------------------------ HTTP ------------------------------ */

    private static Resp post(String path, Map<String, Object> body, String token) throws Exception {
        return call(path, "POST", toJson(body), token);
    }

    private static Resp get(String path, String token) throws Exception {
        return call(path, "GET", null, token);
    }

    private static Resp call(String path, String method, String payload, String token) throws Exception {
        IOException last = null;
        // 已记录的地址优先试，避免每次都等局域网超时
        String first = API_BASE;
        for (int i = 0; i < API_BASES.length; i++) {
            String base = (i == 0) ? first : API_BASES[i];
            if (i > 0 && base.equals(first)) {
                continue;
            }
            try {
                Resp r = callOnce(base, path, method, payload, token);
                if (!base.equals(API_BASE)) {
                    API_BASE = base;
                    Log.i(TAG, "账号服务切换到 " + base);
                }
                return r;
            } catch (IOException e) {
                last = e;
                Log.w(TAG, "账号服务 " + base + " 不可达: " + e.getMessage());
            }
        }
        throw last != null ? last : new ApiException("账号服务不可达");
    }

    private static Resp callOnce(String base, String path, String method, String payload, String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_CONNECT);
        c.setReadTimeout(TIMEOUT_READ);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "VANTA-Android");
        if (token != null && token.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + token);
        }
        if (payload != null) {
            byte[] data = payload.getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(data);
            }
        }
        int status = c.getResponseCode();
        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = readAll(in);
        Map<String, Object> json = MiniJson.parseObject(text);
        long code = json == null ? -1 : MiniJson.lng(json, "code", -1);
        if (json == null || code != 0) {
            String msg = json == null ? "" : MiniJson.str(json, "msg");
            if (msg == null || msg.length() == 0) {
                msg = "服务返回 HTTP " + status + (text.isEmpty() ? "" : "：" + clip(text));
            }
            throw new ApiException(msg);
        }
        Log.d(TAG, method + " " + path + " -> ok");
        return new Resp(json);
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString(StandardCharsets.UTF_8.name());
    }

    private static String clip(String s) {
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    /** 组装扁平请求体 */
    static String toJson(Map<String, Object> m) {
        if (m == null) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(escape(e.getKey())).append("\":");
            Object v = e.getValue();
            if (v instanceof Number || v instanceof Boolean) {
                sb.append(v);
            } else {
                sb.append('"').append(escape(String.valueOf(v))).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }
}
