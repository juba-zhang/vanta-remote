package com.vanta.pc;

import com.vanta.remote.net.MiniJson;

import java.io.ByteArrayOutputStream;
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
 * 账号服务客户端（桌面端 Java 版）。
 *
 * 与 Tauri 0.5 / 安卓 1.9 用的是同一套接口：
 *   响应统一 {"code":0,"msg":"ok",...}；鉴权头 Authorization: Bearer <token>；token 7 天。
 * 只做「主控端」需要的部分：登录 / 注册 / 设备列表 / 连接前校验。
 *
 * 全部同步阻塞，调用方放到后台线程里跑。
 */
final class AccountApi {

    /** 账号服务地址（换域名只改这一行） */
    static final String API_BASE = "https://gaming-emotions-albany-fix.trycloudflare.com";

    /** token 有效期 7 天 */
    static final long TOKEN_TTL_MS = 7L * 24 * 3600 * 1000L;

    private static final int TIMEOUT_CONNECT = 10000;
    private static final int TIMEOUT_READ = 15000;

    static final class ApiException extends Exception {
        ApiException(String msg) {
            super(msg);
        }
    }

    static final class Device {
        String deviceId = "";
        String name = "";
        String os = "";
        String verifyCode = "";
        boolean online;
    }

    private AccountApi() {
    }

    /* ------------------------------ 账号 ------------------------------ */

    static Map<String, Object> register(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("username", username);
        body.put("password", password);
        return post("/api/register", body, null);
    }

    static Map<String, Object> login(String username, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("username", username);
        body.put("password", password);
        return post("/api/login", body, null);
    }

    /* ------------------------------ 设备 ------------------------------ */

    static List<Device> devices(String token) throws Exception {
        Map<String, Object> m = get("/api/devices", token);
        List<Device> out = new ArrayList<Device>();
        for (Map<String, Object> d : MiniJson.list(m, "devices")) {
            Device x = new Device();
            x.deviceId = MiniJson.str(d, "device_id");
            x.name = MiniJson.str(d, "name");
            x.os = MiniJson.str(d, "os");
            x.verifyCode = MiniJson.str(d, "verify_code");
            x.online = MiniJson.bool(d, "online");
            out.add(x);
        }
        return out;
    }

    /** 连接前校验：同账号免 code（传空串） */
    static void lookup(String token, String deviceId, String code) throws Exception {
        String q = "?device_id=" + enc(deviceId) + "&code=" + enc(code == null ? "" : code);
        get("/api/device/lookup" + q, token);
    }

    /* ------------------------------ HTTP ------------------------------ */

    private static Map<String, Object> post(String path, Map<String, Object> body, String token)
            throws Exception {
        return call(path, "POST", toJson(body), token);
    }

    private static Map<String, Object> get(String path, String token) throws Exception {
        return call(path, "GET", null, token);
    }

    private static Map<String, Object> call(String path, String method, String payload, String token)
            throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API_BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_CONNECT);
        c.setReadTimeout(TIMEOUT_READ);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "VANTA-PC-Java/2.5");
        if (token != null && token.length() > 0) {
            c.setRequestProperty("Authorization", "Bearer " + token);
        }
        if (payload != null) {
            byte[] data = payload.getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(data.length);
            OutputStream os = c.getOutputStream();
            try {
                os.write(data);
            } finally {
                os.close();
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
                msg = "服务返回 HTTP " + status
                        + (text.isEmpty() ? "" : "：" + (text.length() > 120 ? text.substring(0, 120) : text));
            }
            throw new ApiException(msg);
        }
        return json;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
        }
        in.close();
        return bo.toString(StandardCharsets.UTF_8.name());
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    static String toJson(Map<String, Object> m) {
        if (m == null) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!first) {
                sb.append(',');
            }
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
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
}
