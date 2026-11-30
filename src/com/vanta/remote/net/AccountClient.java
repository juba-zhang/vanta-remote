package com.vanta.remote.net;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 账号服务客户端（对应 tools/account/VantaAccount.java 的 HTTP API）。
 *
 * 全部方法都是同步阻塞调用，必须在后台线程里跑（UI 里用 new Thread）。
 */
public final class AccountClient {

    public static final String DEFAULT_SERVER = "http://127.0.0.1:9100";

    /** 服务返回的错误（HTTP 状态码 + 服务端文案）。 */
    public static final class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** 一次调用的结果：返回体解析后的对象。 */
    public static final class Resp {
        public final int status;
        public final Map<String, Object> json;
        public final String raw;

        Resp(int status, Map<String, Object> json, String raw) {
            this.status = status;
            this.json = json;
            this.raw = raw;
        }

        public String str(String key) {
            return MiniJson.str(json, key);
        }
    }

    private AccountClient() {
    }

    /* ------------------------------ 会话 ------------------------------ */

    public static Resp register(String server, String account, String password, String nickname)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", account);
        body.put("password", password);
        body.put("nickname", nickname);
        return post(server, "/api/register", body, null);
    }

    public static Resp login(String server, String account, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", account);
        body.put("password", password);
        return post(server, "/api/login", body, null);
    }

    public static Resp me(String server, String token) throws Exception {
        return get(server, "/api/me", token);
    }

    /* ------------------------------ 设备 ------------------------------ */

    public static Resp bindDevice(String server, String token, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        return post(server, "/api/device/bind", body, token);
    }

    public static Resp listDevices(String server, String token) throws Exception {
        return get(server, "/api/device/list", token);
    }

    public static Resp unbind(String server, String token, String deviceId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceId", deviceId);
        return post(server, "/api/device/unbind", body, token);
    }

    public static Resp findDevice(String server, String token, String deviceId) throws Exception {
        return get(server, "/api/device/find?deviceId=" + urlencode(deviceId), token);
    }

    /**
     * 被控端心跳：上报在线状态、中继设备码、中继服务器与局域网地址。
     * 空值不发送，服务端保留上次的值。
     */
    public static Resp heartbeat(String server, String deviceId, String deviceSecret,
                                 String relayCode, String relayHost, int relayPort,
                                 String lanIp, int lanPort)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceId", deviceId);
        body.put("deviceSecret", deviceSecret);
        if (relayCode != null && relayCode.length() > 0) body.put("relayCode", relayCode);
        if (relayHost != null && relayHost.length() > 0) body.put("relayHost", relayHost);
        if (relayPort > 0) body.put("relayPort", relayPort);
        if (lanIp != null && lanIp.length() > 0) body.put("lanIp", lanIp);
        if (lanPort > 0) body.put("lanPort", lanPort);
        return post(server, "/api/device/hb", body, null);
    }

    public static Resp health(String server) throws Exception {
        return get(server, "/api/health", null);
    }

    /* ------------------------------ HTTP ------------------------------ */

    private static Resp post(String server, String path, Map<String, Object> body, String token)
            throws Exception {
        return call(server, path, "POST", toJson(body), token);
    }

    private static Resp get(String server, String path, String token) throws Exception {
        return call(server, path, "GET", null, token);
    }

    private static Resp call(String server, String path, String method, String payload,
                             String token) throws Exception {
        String base = normalize(server);
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/json");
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
        if (status >= 400) {
            String msg = json == null ? "" : MiniJson.str(json, "error");
            if (msg.isEmpty()) msg = "服务返回 " + status;
            throw new ApiException(status, msg);
        }
        return new Resp(status, json, text);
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

    private static String normalize(String server) {
        String s = server == null ? "" : server.trim();
        if (s.isEmpty()) s = DEFAULT_SERVER;
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        return s;
    }

    private static String urlencode(String s) {
        try {
            return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** 组装请求体（只用到扁平对象，值都是字符串/数字/布尔）。 */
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
