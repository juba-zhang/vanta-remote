package com.vanta.remote.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.vanta.remote.net.AccountClient;

/**
 * 账号本地状态：token、uid、用户名、换取时间、本机 device_id、最近一次上报拿到的 verify_code。
 *
 * 服务地址是常量（AccountClient.API_BASE），不再存本地；token 有效期 7 天，本地按
 * issuedAt + TOKEN_TTL_MS 判断，过期就当未登录。
 */
public final class AccountStore {

    private static final String PREF = "vanta_account";

    public static final class Snapshot {
        public String token = "";
        public String uid = "";
        public String username = "";
        /** 换取 token 的时间（毫秒） */
        public long issuedAt = 0;
        /** 本机设备标识（首次生成后固定） */
        public String deviceId = "";
        /** 最近一次上报拿到的 6 位验证码 */
        public String verifyCode = "";

        public boolean loggedIn() {
            return token != null && token.length() > 0
                    && username != null && username.length() > 0
                    && !expired();
        }

        public boolean expired() {
            if (issuedAt <= 0) return true;
            return System.currentTimeMillis() - issuedAt > AccountClient.TOKEN_TTL_MS;
        }

        /** 剩余有效期（秒） */
        public long remainSecs() {
            long used = System.currentTimeMillis() - issuedAt;
            long left = AccountClient.TOKEN_TTL_MS - used;
            return left > 0 ? left / 1000 : 0;
        }

        public String displayName() {
            return username == null ? "" : username;
        }
    }

    private AccountStore() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static Snapshot load(Context c) {
        SharedPreferences p = prefs(c);
        Snapshot s = new Snapshot();
        s.token = p.getString("token", "");
        s.uid = p.getString("uid", "");
        s.username = p.getString("username", "");
        s.issuedAt = p.getLong("issuedAt", 0);
        s.deviceId = p.getString("deviceId", "");
        s.verifyCode = p.getString("verifyCode", "");
        return s;
    }

    public static void save(Context c, Snapshot s) {
        prefs(c).edit()
                .putString("token", s.token == null ? "" : s.token)
                .putString("uid", s.uid == null ? "" : s.uid)
                .putString("username", s.username == null ? "" : s.username)
                .putLong("issuedAt", s.issuedAt)
                .putString("deviceId", s.deviceId == null ? "" : s.deviceId)
                .putString("verifyCode", s.verifyCode == null ? "" : s.verifyCode)
                .apply();
    }

    /** 登录/注册成功后落盘（保留本机 device_id 与验证码） */
    public static void saveLogin(Context c, String token, String uid, String username) {
        Snapshot s = load(c);
        s.token = token;
        s.uid = uid == null ? "" : uid;
        s.username = username;
        s.issuedAt = System.currentTimeMillis();
        save(c, s);
    }

    /** 本机设备标识：没有就生成一个（16 位十六进制）并落盘 */
    public static String ensureDeviceId(Context c) {
        Snapshot s = load(c);
        if (s.deviceId != null && s.deviceId.length() > 0) {
            return s.deviceId;
        }
        String id = genDeviceId();
        s.deviceId = id;
        save(c, s);
        return id;
    }

    private static String genDeviceId() {
        StringBuilder seed = new StringBuilder();
        seed.append(android.os.Build.MODEL == null ? "android" : android.os.Build.MODEL);
        seed.append('|').append(android.os.Build.DEVICE);
        seed.append('|').append(android.os.Build.VERSION.RELEASE);
        seed.append('|').append(android.os.Build.FINGERPRINT == null ? "" : android.os.Build.FINGERPRINT);
        seed.append('|').append(System.currentTimeMillis());
        seed.append('|').append((int) (Math.random() * 100000));

        long h1 = 0xcbf29ce484222325L;
        for (byte b : seed.toString().getBytes()) {
            h1 ^= (b & 0xff);
            h1 *= 0x100000001b3L;
        }
        long h2 = 0x9e3779b97f4a7c15L;
        for (byte b : seed.toString().getBytes()) {
            h2 ^= (b & 0xff);
            h2 *= 0xbf58476d1ce4e5b9L;
            h2 ^= (h2 >>> 29);
        }
        return String.format("%016x%08x", h1, (int) (h2 >>> 32));
    }

    /** 上报成功后保存验证码 */
    public static void saveVerifyCode(Context c, String code) {
        Snapshot s = load(c);
        s.verifyCode = code == null ? "" : code;
        save(c, s);
    }

    public static void clear(Context c) {
        String deviceId = load(c).deviceId;
        prefs(c).edit().clear().apply();
        if (deviceId != null && deviceId.length() > 0) {
            Snapshot s = new Snapshot();
            s.deviceId = deviceId;
            save(c, s);
        }
    }
}
