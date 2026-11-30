package com.vanta.remote.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.vanta.remote.net.AccountClient;

/**
 * 账号本地状态：SharedPreferences 保存服务地址、令牌、账号资料与设备凭证。
 * 令牌有效性由服务端校验，本地只负责持久化。
 */
public final class AccountStore {

    private static final String PREF = "vanta_account";

    public static final class Snapshot {
        public String server = AccountClient.DEFAULT_SERVER;
        public String token = "";
        public String account = "";
        public String nickname = "";
        public String deviceId = "";
        public String deviceSecret = "";

        public boolean loggedIn() {
            return token != null && token.length() > 0 && account != null && account.length() > 0;
        }

        public boolean hasDevice() {
            return deviceId != null && deviceId.length() > 0
                    && deviceSecret != null && deviceSecret.length() > 0;
        }

        public String displayName() {
            return nickname != null && nickname.length() > 0 ? nickname : account;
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
        s.server = p.getString("server", AccountClient.DEFAULT_SERVER);
        if (s.server == null || s.server.length() == 0) s.server = AccountClient.DEFAULT_SERVER;
        s.token = p.getString("token", "");
        s.account = p.getString("account", "");
        s.nickname = p.getString("nickname", "");
        s.deviceId = p.getString("deviceId", "");
        s.deviceSecret = p.getString("deviceSecret", "");
        return s;
    }

    public static void save(Context c, Snapshot s) {
        prefs(c).edit()
                .putString("server", s.server)
                .putString("token", s.token)
                .putString("account", s.account)
                .putString("nickname", s.nickname)
                .putString("deviceId", s.deviceId)
                .putString("deviceSecret", s.deviceSecret)
                .apply();
    }

    /** 登录成功后落盘（保留已绑定的设备凭证，换账号时才清空）。 */
    public static void saveLogin(Context c, String server, String token, String account, String nickname) {
        Snapshot old = load(c);
        Snapshot s = new Snapshot();
        s.server = server;
        s.token = token;
        s.account = account;
        s.nickname = nickname;
        if (old.account != null && old.account.equals(account)) {
            s.deviceId = old.deviceId;
            s.deviceSecret = old.deviceSecret;
        }
        save(c, s);
    }

    public static void saveDevice(Context c, String deviceId, String deviceSecret) {
        Snapshot s = load(c);
        s.deviceId = deviceId;
        s.deviceSecret = deviceSecret;
        save(c, s);
    }

    public static void clear(Context c) {
        prefs(c).edit().clear().apply();
    }
}
