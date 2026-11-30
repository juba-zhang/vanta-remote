import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * VANTA 账号服务（单文件、零依赖、纯 JDK）。
 *
 * 作用：注册 / 登录 / 令牌 / 账号设备绑定与在线状态，供桌面端与手机端共用一套账号，
 * 让「全部设备」显示账号下的设备，而不是只看本机历史。
 *
 * 用法：
 *   java -jar vanta-account.jar --port 9100
 *   java -jar vanta-account.jar --port 9100 --data D:\vanta\account.tsv --secret D:\vanta\account.key
 *
 * 参数：
 *   --port N      监听端口，默认 9100
 *   --data FILE   账号与设备数据文件（TSV），默认 ./account.tsv
 *   --secret FILE 令牌签名密钥，默认 ./account.key（不存在会自动生成 32 字节随机密钥）
 *   --hb-ttl SEC  心跳超时秒数，超过即视为离线，默认 60
 *
 * HTTP API（请求/响应都是 JSON）：
 *   POST /api/register           {account,password,nickname}       → {token,user:{account,nickname}}
 *   POST /api/login              {account,password}                → {token,user:{account,nickname}}
 *   GET  /api/me                 (Bearer)                          → {account,nickname,devices}
 *   POST /api/device/bind        (Bearer) {name}                   → {deviceId,deviceSecret}
 *   GET  /api/device/list        (Bearer)                          → {devices:[{id,name,online,lastSeen,relayCode,relayHost,relayPort,lanIp,lanPort}]}
 *   POST /api/device/unbind      (Bearer) {deviceId}               → {ok}
 *   POST /api/device/hb          {deviceId,deviceSecret,relayCode,relayHost,relayPort,lanIp,lanPort} → {ok}（被控端心跳）
 *   GET  /api/device/find        (Bearer) ?deviceId=xxx            → {id,name,online,relayCode,lastSeen}
 *   GET  /api/health                                               → {ok,time,users,devices}
 */
public final class VantaAccount {

    /* ------------------------------ 启动 ------------------------------ */

    private static int port = 9100;
    private static Path dataFile = Paths.get("account.tsv");
    private static Path secretFile = Paths.get("account.key");
    private static int hbTtlSec = 60;

    private static byte[] secretKey;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, User> users = new ConcurrentHashMap<>();
    private static final Map<String, Device> devices = new ConcurrentHashMap<>();
    /** deviceId → 最后心跳毫秒 */
    private static final Map<String, Long> heartbeat = new ConcurrentHashMap<>();

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--data" -> dataFile = Paths.get(args[++i]);
                case "--secret" -> secretFile = Paths.get(args[++i]);
                case "--hb-ttl" -> hbTtlSec = Integer.parseInt(args[++i]);
                case "--help", "-h" -> {
                    System.out.println("用法: java -jar vanta-account.jar [--port 9100] [--data account.tsv] [--secret account.key] [--hb-ttl 60]");
                    return;
                }
                default -> System.out.println("忽略未知参数: " + a);
            }
        }
        secretKey = loadOrCreateSecret();
        load();
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 64);
        server.createContext("/api/", VantaAccount::handle);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        log("VANTA 账号服务已启动，监听 " + port);
        log("数据文件: " + dataFile.toAbsolutePath() + "（用户 " + users.size() + "，设备 " + devices.size() + "）");
        log("接口: /api/register /api/login /api/me /api/device/{bind,list,unbind,hb,find} /api/health");
    }

    /* ------------------------------ 路由 ------------------------------ */

    private static void handle(HttpExchange ex) {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        try {
            if ("GET".equals(method) && path.equals("/api/health")) {
                json(ex, 200, "{\"ok\":true,\"time\":" + System.currentTimeMillis()
                        + ",\"users\":" + users.size() + ",\"devices\":" + devices.size() + "}");
                return;
            }
            if ("POST".equals(method) && path.equals("/api/register")) {
                register(ex);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/login")) {
                login(ex);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/me")) {
                me(ex);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/device/bind")) {
                bind(ex);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/device/list")) {
                listDevices(ex);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/device/unbind")) {
                unbind(ex);
                return;
            }
            if ("POST".equals(method) && path.equals("/api/device/hb")) {
                heartbeatCall(ex);
                return;
            }
            if ("GET".equals(method) && path.equals("/api/device/find")) {
                findDevice(ex);
                return;
            }
            json(ex, 404, "{\"error\":\"未知接口\"}");
        } catch (ApiError e) {
            json(ex, e.status, "{\"error\":" + quote(e.getMessage()) + "}");
        } catch (Throwable t) {
            log("请求异常 " + method + " " + path + ": " + t);
            json(ex, 500, "{\"error\":" + quote("服务内部错误") + "}");
        } finally {
            ex.close();
        }
    }

    /* ------------------------------ 账号 ------------------------------ */

    private static void register(HttpExchange ex) throws Exception {
        Map<String, String> req = readJson(ex);
        String account = norm(req.get("account"));
        String password = req.get("password");
        String nickname = norm(req.getOrDefault("nickname", ""));
        checkAccount(account);
        checkPassword(password);
        if (users.containsKey(account)) {
            throw new ApiError(409, "账号已存在");
        }
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        User u = new User();
        u.account = account;
        u.salt = salt;
        u.hash = pbkdf2(password, salt);
        u.nickname = nickname.isEmpty() ? account : nickname;
        u.createdAt = System.currentTimeMillis();
        users.put(account, u);
        save();
        log("注册新账号: " + account);
        String token = issueToken(account);
        json(ex, 200, "{\"token\":" + quote(token) + ",\"user\":" + userJson(u) + "}");
    }

    private static void login(HttpExchange ex) throws Exception {
        Map<String, String> req = readJson(ex);
        String account = norm(req.get("account"));
        String password = req.get("password");
        if (account.isEmpty() || password == null || password.isEmpty()) {
            throw new ApiError(400, "账号或密码为空");
        }
        User u = users.get(account);
        if (u == null) {
            // 不暴露账号是否存在
            throw new ApiError(401, "账号或密码错误");
        }
        byte[] got = pbkdf2(password, u.salt);
        if (!MessageDigest.isEqual(got, u.hash)) {
            throw new ApiError(401, "账号或密码错误");
        }
        String token = issueToken(account);
        log("登录: " + account);
        json(ex, 200, "{\"token\":" + quote(token) + ",\"user\":" + userJson(u) + "}");
    }

    private static void me(HttpExchange ex) throws Exception {
        String account = requireAccount(ex);
        User u = users.get(account);
        if (u == null) {
            throw new ApiError(401, "账号不存在");
        }
        int count = 0;
        for (Device d : devices.values()) {
            if (d.account.equals(account)) {
                count++;
            }
        }
        json(ex, 200, "{\"account\":" + quote(u.account) + ",\"nickname\":" + quote(u.nickname)
                + ",\"devices\":" + count + "}");
    }

    /* ------------------------------ 设备 ------------------------------ */

    private static void bind(HttpExchange ex) throws Exception {
        String account = requireAccount(ex);
        Map<String, String> req = readJson(ex);
        String name = norm(req.getOrDefault("name", "我的电脑"));
        if (name.length() > 40) {
            name = name.substring(0, 40);
        }
        Device d = new Device();
        d.id = randomId(9);
        d.secret = randomId(24);
        d.account = account;
        d.name = name;
        d.createdAt = System.currentTimeMillis();
        d.lastSeen = 0;
        devices.put(d.id, d);
        save();
        log("账号 " + account + " 绑定设备 " + name + " → " + d.id);
        json(ex, 200, "{\"deviceId\":" + quote(d.id) + ",\"deviceSecret\":" + quote(d.secret) + "}");
    }

    private static void listDevices(HttpExchange ex) throws Exception {
        String account = requireAccount(ex);
        StringBuilder sb = new StringBuilder("{\"devices\":[");
        boolean first = true;
        for (Device d : devices.values()) {
            if (!d.account.equals(account)) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(deviceJson(d, true));
        }
        sb.append("]}");
        json(ex, 200, sb.toString());
    }

    private static void unbind(HttpExchange ex) throws Exception {
        String account = requireAccount(ex);
        Map<String, String> req = readJson(ex);
        String id = norm(req.get("deviceId"));
        Device d = devices.get(id);
        if (d == null || !d.account.equals(account)) {
            throw new ApiError(404, "设备不存在");
        }
        devices.remove(id);
        heartbeat.remove(id);
        save();
        log("账号 " + account + " 解绑设备 " + d.name + "（" + id + "）");
        json(ex, 200, "{\"ok\":true}");
    }

    private static void heartbeatCall(HttpExchange ex) throws Exception {
        Map<String, String> req = readJson(ex);
        String id = norm(req.get("deviceId"));
        String secret = norm(req.get("deviceSecret"));
        Device d = devices.get(id);
        if (d == null || !d.secret.equals(secret)) {
            throw new ApiError(401, "设备凭证无效");
        }
        d.lastSeen = System.currentTimeMillis();
        String relayCode = norm(req.getOrDefault("relayCode", ""));
        if (!relayCode.isEmpty()) {
            d.relayCode = relayCode;
        }
        String relayHost = norm(req.getOrDefault("relayHost", ""));
        if (!relayHost.isEmpty()) {
            d.relayHost = relayHost;
        }
        String relayPort = norm(req.getOrDefault("relayPort", ""));
        if (!relayPort.isEmpty()) {
            try {
                int p = Integer.parseInt(relayPort);
                if (p > 0 && p < 65536) {
                    d.relayPort = p;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        String lanIp = norm(req.getOrDefault("lanIp", ""));
        if (!lanIp.isEmpty() && lanIp.length() <= 64) {
            d.lanIp = lanIp;
        }
        String lanPort = norm(req.getOrDefault("lanPort", ""));
        if (!lanPort.isEmpty()) {
            try {
                int p = Integer.parseInt(lanPort);
                if (p > 0 && p < 65536) {
                    d.lanPort = p;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        heartbeat.put(id, d.lastSeen);
        saveThrottled();
        json(ex, 200, "{\"ok\":true}");
    }

    private static void findDevice(HttpExchange ex) throws Exception {
        String account = requireAccount(ex);
        String q = ex.getRequestURI().getQuery();
        String id = "";
        if (q != null) {
            for (String kv : q.split("&")) {
                int i = kv.indexOf('=');
                if (i > 0 && kv.substring(0, i).equals("deviceId")) {
                    id = java.net.URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8);
                }
            }
        }
        Device d = devices.get(id);
        if (d == null || !d.account.equals(account)) {
            throw new ApiError(404, "设备不存在或不属于当前账号");
        }
        json(ex, 200, deviceJson(d, false));
    }

    /* ------------------------------ 令牌 ------------------------------ */

    private static String issueToken(String account) throws Exception {
        long exp = System.currentTimeMillis() + 30L * 24 * 3600 * 1000; // 30 天
        String payload = b64(account.getBytes(StandardCharsets.UTF_8)) + "." + exp;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secretKey, "HmacSHA256"));
        byte[] sig = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return payload + "." + b64(sig);
    }

    private static String verifyToken(String token) {
        if (token == null) {
            return null;
        }
        String[] p = token.split("\\.");
        if (p.length != 3) {
            return null;
        }
        try {
            String payload = p[0] + "." + p[1];
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey, "HmacSHA256"));
            byte[] expect = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            byte[] got = Base64.getUrlDecoder().decode(p[2]);
            if (!MessageDigest.isEqual(expect, got)) {
                return null;
            }
            long exp = Long.parseLong(p[1]);
            if (System.currentTimeMillis() > exp) {
                return null;
            }
            return new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String requireAccount(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new ApiError(401, "缺少令牌");
        }
        String account = verifyToken(auth.substring(7).trim());
        if (account == null) {
            throw new ApiError(401, "令牌无效或已过期");
        }
        return account;
    }

    /* ------------------------------ 存储 ------------------------------ */

    private static void load() throws IOException {
        if (!Files.exists(dataFile)) {
            Files.createDirectories(dataFile.toAbsolutePath().getParent());
            Files.writeString(dataFile, "");
            return;
        }
        for (String line : Files.readAllLines(dataFile, StandardCharsets.UTF_8)) {
            if (line.isEmpty()) {
                continue;
            }
            String[] f = line.split("\t", -1);
            try {
                if (f[0].equals("U") && f.length >= 6) {
                    User u = new User();
                    u.account = f[1];
                    u.salt = Base64.getDecoder().decode(f[2]);
                    u.hash = Base64.getDecoder().decode(f[3]);
                    u.nickname = f[4];
                    u.createdAt = Long.parseLong(f[5]);
                    users.put(u.account, u);
                } else if (f[0].equals("D") && f.length >= 8) {
                    Device d = new Device();
                    d.id = f[1];
                    d.secret = f[2];
                    d.account = f[3];
                    d.name = f[4];
                    d.createdAt = Long.parseLong(f[5]);
                    d.lastSeen = Long.parseLong(f[6]);
                    d.relayCode = f[7];
                    if (f.length >= 10) {
                        d.relayHost = f[8];
                        try {
                            d.relayPort = Integer.parseInt(f[9]);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (f.length >= 12) {
                        d.lanIp = f[10];
                        try {
                            d.lanPort = Integer.parseInt(f[11]);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    // 服务刚重启时按上次心跳续上在线状态，避免所有设备瞬间变离线
                    if (System.currentTimeMillis() - d.lastSeen < hbTtlSec * 1000L) {
                        heartbeat.put(d.id, d.lastSeen);
                    }
                    devices.put(d.id, d);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static synchronized void save() {
        StringBuilder sb = new StringBuilder();
        for (User u : users.values()) {
            sb.append("U\t").append(u.account).append('\t')
                    .append(Base64.getEncoder().encodeToString(u.salt)).append('\t')
                    .append(Base64.getEncoder().encodeToString(u.hash)).append('\t')
                    .append(sanitize(u.nickname)).append('\t')
                    .append(u.createdAt).append('\n');
        }
        for (Device d : devices.values()) {
            sb.append("D\t").append(d.id).append('\t').append(d.secret).append('\t')
                    .append(d.account).append('\t').append(sanitize(d.name)).append('\t')
                    .append(d.createdAt).append('\t').append(d.lastSeen).append('\t')
                    .append(sanitize(d.relayCode)).append('\t')
                    .append(sanitize(d.relayHost)).append('\t').append(d.relayPort).append('\t')
                    .append(sanitize(d.lanIp)).append('\t').append(d.lanPort).append('\n');
        }
        try {
            Files.createDirectories(dataFile.toAbsolutePath().getParent());
            Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, dataFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            log("保存数据失败: " + t);
        }
    }

    private static long lastSaveAt = 0;

    /** 心跳很频繁，最多每 5 秒落盘一次 */
    private static synchronized void saveThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastSaveAt < 5000) {
            return;
        }
        lastSaveAt = now;
        save();
    }

    private static String sanitize(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ');
    }

    private static byte[] loadOrCreateSecret() throws IOException {
        if (Files.exists(secretFile)) {
            return Base64.getDecoder().decode(Files.readString(secretFile, StandardCharsets.UTF_8).trim());
        }
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        Files.createDirectories(secretFile.toAbsolutePath().getParent());
        Files.writeString(secretFile, Base64.getEncoder().encodeToString(key), StandardCharsets.UTF_8);
        log("已生成新的令牌密钥: " + secretFile.toAbsolutePath());
        return key;
    }

    /* ------------------------------ 工具 ------------------------------ */

    private static byte[] pbkdf2(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 120_000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    private static void checkAccount(String account) {
        if (account.length() < 3 || account.length() > 32) {
            throw new ApiError(400, "账号长度需 3-32 个字符");
        }
        for (int i = 0; i < account.length(); i++) {
            char c = account.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '@' || c == '.';
            if (!ok) {
                throw new ApiError(400, "账号只能包含字母、数字、_ - @ .");
            }
        }
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < 6) {
            throw new ApiError(400, "密码至少 6 位");
        }
        if (password.length() > 128) {
            throw new ApiError(400, "密码太长");
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim();
    }

    private static String randomId(int len) {
        String alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String b64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    private static String quote(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String userJson(User u) {
        return "{\"account\":" + quote(u.account) + ",\"nickname\":" + quote(u.nickname) + "}";
    }

    private static String deviceJson(Device d, boolean withId) {
        boolean online = isOnline(d.id);
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"id\":").append(quote(d.id)).append(',');
        sb.append("\"name\":").append(quote(d.name)).append(',');
        sb.append("\"online\":").append(online).append(',');
        sb.append("\"lastSeen\":").append(d.lastSeen).append(',');
        sb.append("\"relayCode\":").append(quote(d.relayCode == null ? "" : d.relayCode)).append(',');
        sb.append("\"relayHost\":").append(quote(d.relayHost == null ? "" : d.relayHost)).append(',');
        sb.append("\"relayPort\":").append(d.relayPort).append(',');
        sb.append("\"lanIp\":").append(quote(d.lanIp == null ? "" : d.lanIp)).append(',');
        sb.append("\"lanPort\":").append(d.lanPort);
        if (!withId) {
            sb.append(",\"createdAt\":").append(d.createdAt);
        }
        return sb.append('}').toString();
    }

    private static boolean isOnline(String deviceId) {
        Long t = heartbeat.get(deviceId);
        return t != null && System.currentTimeMillis() - t < hbTtlSec * 1000L;
    }

    private static Map<String, String> readJson(HttpExchange ex) throws IOException {
        return parseFlatJson(readBody(ex));
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 64 * 1024) {
                    throw new ApiError(413, "请求体过大");
                }
            }
            return bo.toString(StandardCharsets.UTF_8);
        }
    }

    /**
     * 极简扁平 JSON 解析：只支持 {"k":"v","k2":123,"k3":true}。
     * 账号服务的请求体都是这个形状，没必要引入 JSON 库。
     */
    private static Map<String, String> parseFlatJson(String s) {
        Map<String, String> out = new LinkedHashMap<>();
        if (s == null) {
            return out;
        }
        int i = 0;
        int n = s.length();
        while (i < n && s.charAt(i) != '{') {
            i++;
        }
        while (i < n) {
            int k0 = s.indexOf('"', i);
            if (k0 < 0) {
                break;
            }
            int k1 = s.indexOf('"', k0 + 1);
            if (k1 < 0) {
                break;
            }
            String key = s.substring(k0 + 1, k1);
            int colon = s.indexOf(':', k1);
            if (colon < 0) {
                break;
            }
            int v = colon + 1;
            while (v < n && Character.isWhitespace(s.charAt(v))) {
                v++;
            }
            String value;
            if (v < n && s.charAt(v) == '"') {
                StringBuilder sb = new StringBuilder();
                int j = v + 1;
                while (j < n) {
                    char c = s.charAt(j);
                    if (c == '\\' && j + 1 < n) {
                        char e = s.charAt(j + 1);
                        switch (e) {
                            case 'n' -> sb.append('\n');
                            case 'r' -> sb.append('\r');
                            case 't' -> sb.append('\t');
                            case 'u' -> {
                                if (j + 5 < n) {
                                    try {
                                        sb.append((char) Integer.parseInt(s.substring(j + 2, j + 6), 16));
                                        j += 4;
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                            default -> sb.append(e);
                        }
                        j += 2;
                        continue;
                    }
                    if (c == '"') {
                        break;
                    }
                    sb.append(c);
                    j++;
                }
                value = sb.toString();
                i = j + 1;
            } else {
                int j = v;
                while (j < n && s.charAt(j) != ',' && s.charAt(j) != '}') {
                    j++;
                }
                value = s.substring(v, j).trim();
                i = j + 1;
            }
            out.put(key, value);
        }
        return out;
    }

    private static void json(HttpExchange ex, int status, String body) {
        try {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            ex.sendResponseHeaders(status, data.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(data);
            }
        } catch (IOException ignored) {
        }
    }

    private static void log(String msg) {
        System.out.println("[" + new SimpleDateFormat("HH:mm:ss").format(new Date()) + "] " + msg);
    }

    /* ------------------------------ 数据类 ------------------------------ */

    private static final class ApiError extends RuntimeException {
        final int status;

        ApiError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final class User {
        String account;
        byte[] salt;
        byte[] hash;
        String nickname;
        long createdAt;
    }

    private static final class Device {
        String id;
        String secret;
        String account;
        String name;
        long createdAt;
        long lastSeen;
        String relayCode = "";
        String relayHost = "";
        int relayPort = 0;
        String lanIp = "";
        int lanPort = 0;
    }

    @SuppressWarnings("unused")
    private static File repoRootHint() {
        return new File(".");
    }

    @SuppressWarnings("unused")
    private static List<String> unusedList() {
        return new ArrayList<>();
    }
}
