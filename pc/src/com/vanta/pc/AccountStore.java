package com.vanta.pc;

import com.vanta.remote.net.MiniJson;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 桌面端账号本地状态：token / uid / username / 换取时间 + 中继地址记忆。
 *
 * 文件：%USERPROFILE%\.vanta\account.json（Java 8 目标编译，不能依赖新版 API）
 * token 有效期 7 天，过期就当未登录。
 */
final class AccountStore {

    private static final String DIR = ".vanta";
    private static final String FILE = "account.json";

    static String token = "";
    static String uid = "";
    static String username = "";
    static long issuedAt = 0;
    static String relayHost = "";
    static int relayPort = 9000;
    static boolean relayTls = true;

    private AccountStore() {
    }

    static boolean loggedIn() {
        return token != null && token.length() > 0
                && username != null && username.length() > 0
                && System.currentTimeMillis() - issuedAt <= AccountApi.TOKEN_TTL_MS;
    }

    /** 剩余有效期（天） */
    static long remainDays() {
        long left = AccountApi.TOKEN_TTL_MS - (System.currentTimeMillis() - issuedAt);
        return left > 0 ? left / (24 * 3600 * 1000L) : 0;
    }

    private static File file() {
        String home = System.getProperty("user.home");
        if (home == null || home.isEmpty()) {
            home = ".";
        }
        return new File(new File(home, DIR), FILE);
    }

    static void load() {
        File f = file();
        if (!f.isFile()) {
            return;
        }
        try {
            byte[] buf = new byte[(int) Math.min(f.length(), 65536)];
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            try {
                raf.readFully(buf);
            } finally {
                raf.close();
            }
            Map<String, Object> m = MiniJson.parseObject(new String(buf, StandardCharsets.UTF_8));
            if (m == null) {
                return;
            }
            token = MiniJson.str(m, "token");
            uid = MiniJson.str(m, "uid");
            username = MiniJson.str(m, "username");
            issuedAt = MiniJson.lng(m, "issuedAt", 0);
            relayHost = MiniJson.str(m, "relayHost");
            relayPort = (int) MiniJson.lng(m, "relayPort", 9000);
            relayTls = MiniJson.bool(m, "relayTls");
            if (!loggedIn()) {
                token = "";
                username = "";
                issuedAt = 0;
            }
        } catch (Throwable ignored) {
        }
    }

    static void save() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("token", token == null ? "" : token);
        m.put("uid", uid == null ? "" : uid);
        m.put("username", username == null ? "" : username);
        m.put("issuedAt", issuedAt);
        m.put("relayHost", relayHost == null ? "" : relayHost);
        m.put("relayPort", relayPort);
        m.put("relayTls", relayTls);
        File f = file();
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            byte[] data = AccountApi.toJson(m).getBytes(StandardCharsets.UTF_8);
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            try {
                raf.setLength(0);
                raf.write(data);
            } finally {
                raf.close();
            }
        } catch (IOException ignored) {
        }
    }

    static void setLogin(String newToken, String newUid, String user) {
        token = newToken == null ? "" : newToken;
        uid = newUid == null ? "" : newUid;
        username = user == null ? "" : user;
        issuedAt = System.currentTimeMillis();
        save();
    }

    static void clearLogin() {
        token = "";
        uid = "";
        username = "";
        issuedAt = 0;
        save();
    }

    static void rememberRelay(String host, int port, boolean tls) {
        relayHost = host == null ? "" : host;
        relayPort = port;
        relayTls = tls;
        save();
    }
}
