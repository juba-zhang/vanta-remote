package com.vanta.remote.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.vanta.remote.net.AccountClient;
import com.vanta.remote.net.MiniJson;
import com.vanta.remote.util.AccountStore;

import java.util.List;
import java.util.Map;

/**
 * 账号页：注册 / 登录 / 本机绑定 / 账号设备列表。
 *
 * 界面沿用 VANTA 安卓端的卡片风格；所有网络调用都在后台线程，
 * 结果回到 UI 线程刷新（和 HostActivity 的写法一致）。
 */
public final class AccountActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout root;
    private LinearLayout contentBox;
    private LinearLayout deviceBox;
    private TextView statusText;
    private EditText serverInput;
    private EditText accountInput;
    private EditText passwordInput;
    private EditText nicknameInput;
    private LinearLayout nickRow;
    private TextView submitBtn;
    private int mode = 0; // 0=登录 1=注册
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        root = Ui.column(this);
        int hpad = Ui.dp(this, 20);
        root.setPadding(hpad, Ui.dp(this, 22), hpad, Ui.dp(this, 20));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout head = Ui.row(this);
        TextView back = Ui.text(this, "‹", 24f, Ui.TEXT_DIM);
        back.setPadding(0, 0, Ui.dp(this, 10), 0);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        head.addView(back);
        LinearLayout headCol = Ui.column(this);
        headCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        headCol.addView(Ui.kicker(this, "账号"));
        TextView title = Ui.hero(this, "VANTA 账号");
        title.setPadding(0, Ui.dp(this, 4), 0, 0);
        headCol.addView(title);
        head.addView(headCol);
        root.addView(head);

        TextView sub = Ui.text(this, "登录后，你的设备不用再互抄识别码", 12.5f, Ui.TEXT_DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 16));
        root.addView(sub);

        contentBox = Ui.column(this);
        root.addView(contentBox, Ui.lpMatchWrap());

        setContentView(scroll);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    /* ------------------------------ 渲染 ------------------------------ */

    private void render() {
        contentBox.removeAllViews();
        AccountStore.Snapshot s = AccountStore.load(this);
        if (s.loggedIn()) {
            renderLoggedIn(s);
        } else {
            renderLoginForm(s);
        }
    }

    private void renderLoginForm(AccountStore.Snapshot s) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.cardTitle(this, "登录 / 注册"));

        LinearLayout seg = Ui.segmented(this, new String[]{"登录", "注册"}, mode,
                new Ui.OnSegmentChanged() {
                    @Override
                    public void onChanged(int index) {
                        mode = index;
                        nickRow.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
                        submitBtn.setText(index == 1 ? "注册并登录" : "登录");
                    }
                });
        card.addView(seg, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 12));
        card.addView(Ui.caption(this, "账号服务地址"));
        serverInput = Ui.input(this, AccountClient.DEFAULT_SERVER);
        serverInput.setText(s.server);
        card.addView(serverInput, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 10));
        card.addView(Ui.caption(this, "账号"));
        accountInput = Ui.input(this, "3-20 位字母数字");
        accountInput.setInputType(InputType.TYPE_CLASS_TEXT);
        card.addView(accountInput, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 10));
        card.addView(Ui.caption(this, "密码"));
        passwordInput = Ui.input(this, "至少 6 位");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(passwordInput, Ui.lpMatchWrap());

        nickRow = Ui.column(this);
        nickRow.addView(Ui.space(this, 10));
        nickRow.addView(Ui.caption(this, "昵称"));
        nicknameInput = Ui.input(this, "显示名，随便起");
        nickRow.addView(nicknameInput, Ui.lpMatchWrap());
        nickRow.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        card.addView(nickRow, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 14));
        submitBtn = Ui.primaryButton(this, mode == 1 ? "注册并登录" : "登录",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        doSubmit();
                    }
                });
        card.addView(submitBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        statusText = Ui.text(this, "", 12.5f, Ui.TEXT_DIM);
        statusText.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(statusText);

        contentBox.addView(card, Ui.lpMatchWrap());

        TextView tip = Ui.faint(this, "令牌只存在本机，密码不会保存在手机上；服务端存的是 PBKDF2 摘要。");
        tip.setPadding(0, Ui.dp(this, 12), 0, 0);
        contentBox.addView(tip);
    }

    private void renderLoggedIn(AccountStore.Snapshot s) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.cardTitle(this, "已登录"));

        TextView name = Ui.text(this, s.displayName(), 20f, Ui.TEXT);
        name.setTypeface(Ui.SANS_MED);
        name.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
        card.addView(name);

        card.addView(Ui.kvRow(this, "账号", s.account));
        card.addView(Ui.kvRow(this, "服务", s.server));
        card.addView(Ui.kvRow(this, "本机设备", s.hasDevice() ? s.deviceId : "未绑定"));

        card.addView(Ui.space(this, 10));
        if (s.hasDevice()) {
            TextView bound = Ui.text(this, "本机已作为账号设备 · 心跳由被控服务上报", 12f, Ui.TEXT_DIM);
            card.addView(bound);
        } else {
            TextView bind = Ui.primaryButton(this, "绑定本机为账号设备", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    doBind();
                }
            });
            card.addView(bind, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        }

        card.addView(Ui.space(this, 10));
        TextView logout = Ui.secondaryButton(this, "退出登录", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AccountStore.clear(AccountActivity.this);
                mode = 0;
                render();
            }
        });
        card.addView(logout, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));

        statusText = Ui.text(this, "", 12.5f, Ui.TEXT_DIM);
        statusText.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(statusText);

        contentBox.addView(card, Ui.lpMatchWrap());

        LinearLayout devCard = Ui.card(this);
        LinearLayout devHead = Ui.row(this);
        devHead.addView(Ui.caption(this, "账号设备"));
        LinearLayout refreshWrap = Ui.row(this);
        refreshWrap.setGravity(Gravity.END);
        refreshWrap.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = Ui.text(this, "刷新", 12.5f, Ui.ACCENT);
        refresh.setTypeface(Ui.SANS_MED);
        refresh.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doList();
            }
        });
        refreshWrap.addView(refresh);
        devHead.addView(refreshWrap);
        devCard.addView(devHead);

        deviceBox = Ui.column(this);
        deviceBox.setPadding(0, Ui.dp(this, 8), 0, 0);
        devCard.addView(deviceBox);
        contentBox.addView(devCard, Ui.lpMatchWrap());
        LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) devCard.getLayoutParams();
        dlp.topMargin = Ui.dp(this, 12);

        doList();
    }

    /* ------------------------------ 动作 ------------------------------ */

    private void doSubmit() {
        if (busy) return;
        final String server = String.valueOf(serverInput.getText()).trim();
        final String account = String.valueOf(accountInput.getText()).trim();
        final String password = String.valueOf(passwordInput.getText());
        final String nickname = nicknameInput == null ? "" : String.valueOf(nicknameInput.getText()).trim();
        if (account.length() < 3) {
            setStatus("账号至少 3 位", Ui.ERR);
            return;
        }
        if (password.length() < 6) {
            setStatus("密码至少 6 位", Ui.ERR);
            return;
        }
        setBusy(true);
        setStatus(mode == 1 ? "注册中…" : "登录中…", Ui.TEXT_DIM);
        final int m = mode;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AccountClient.Resp r = m == 1
                            ? AccountClient.register(server, account, password, nickname)
                            : AccountClient.login(server, account, password);
                    final String token = r.str("token");
                    Map<String, Object> user = r.json == null ? null
                            : (r.json.get("user") instanceof Map
                            ? castMap(r.json.get("user")) : null);
                    final String acc = user == null ? account : MiniJson.str(user, "account");
                    final String nick = user == null ? nickname : MiniJson.str(user, "nickname");
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            AccountStore.saveLogin(AccountActivity.this, server, token, acc, nick);
                            setBusy(false);
                            render();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            setStatus(text(e), Ui.ERR);
                        }
                    });
                }
            }
        }, "vanta-acct-login").start();
    }

    private void doBind() {
        final AccountStore.Snapshot s = AccountStore.load(this);
        setStatus("绑定中…", Ui.TEXT_DIM);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = android.os.Build.MODEL == null ? "我的手机" : android.os.Build.MODEL;
                    AccountClient.Resp r = AccountClient.bindDevice(s.server, s.token, name);
                    final String id = r.str("deviceId");
                    final String secret = r.str("deviceSecret");
                    AccountStore.saveDevice(AccountActivity.this, id, secret);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            render();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setStatus(text(e), Ui.ERR);
                        }
                    });
                }
            }
        }, "vanta-acct-bind").start();
    }

    private void doList() {
        final AccountStore.Snapshot s = AccountStore.load(this);
        if (!s.loggedIn() || deviceBox == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AccountClient.Resp r = AccountClient.listDevices(s.server, s.token);
                    final List<Map<String, Object>> list = MiniJson.list(r.json, "devices");
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            renderDevices(s, list);
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (statusText != null) setStatus(text(e), Ui.ERR);
                        }
                    });
                }
            }
        }, "vanta-acct-list").start();
    }

    private void renderDevices(AccountStore.Snapshot me, List<Map<String, Object>> list) {
        if (deviceBox == null) return;
        deviceBox.removeAllViews();
        if (list.isEmpty()) {
            deviceBox.addView(Ui.text(this, "还没有设备 · 在被控手机上点「绑定本机」", 12.5f, Ui.TEXT_FAINT));
            return;
        }
        for (final Map<String, Object> d : list) {
            final String id = MiniJson.str(d, "id");
            String name = MiniJson.str(d, "name");
            if (name.length() == 0) name = "未命名设备";
            boolean online = MiniJson.bool(d, "online");
            String relayCode = MiniJson.str(d, "relayCode");
            String relayHost = MiniJson.str(d, "relayHost");
            int relayPort = MiniJson.num(d, "relayPort", 0);
            String lanIp = MiniJson.str(d, "lanIp");
            int lanPort = MiniJson.num(d, "lanPort", 0);
            boolean self = id.equals(me.deviceId);

            LinearLayout row = Ui.row(this);
            row.setBackground(Ui.rowBackground(this));
            row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            row.setClickable(true);
            row.setFocusable(true);
            LinearLayout.LayoutParams rlp = Ui.lpMatchWrap();
            rlp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rlp);

            View dot = Ui.dot(this, online ? Ui.OK : Ui.TEXT_FAINT, 8);
            LinearLayout.LayoutParams dotLp = (LinearLayout.LayoutParams) dot.getLayoutParams();
            dotLp.gravity = Gravity.CENTER_VERTICAL;
            dotLp.rightMargin = Ui.dp(this, 10);
            row.addView(dot);

            LinearLayout col = Ui.column(this);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView t = Ui.text(this, name + (self ? "（本机）" : ""), 14.5f, Ui.TEXT);
            t.setTypeface(Ui.SANS_MED);
            col.addView(t);
            StringBuilder sub = new StringBuilder(online ? "在线" : "离线");
            sub.append(" · ").append(id);
            if (lanIp.length() > 0) sub.append(" · 局域网 ").append(lanIp);
            if (relayCode.length() > 0) sub.append(" · 中继 ").append(relayCode);
            TextView s2 = Ui.text(this, sub.toString(), 11.5f, Ui.TEXT_DIM);
            s2.setPadding(0, Ui.dp(this, 3), 0, 0);
            col.addView(s2);
            row.addView(col);

            final boolean hasLan = lanIp.length() > 0;
            final boolean hasRelay = relayCode.length() > 0;
            final boolean canConnect = !self && (hasLan || hasRelay);
            TextView open = Ui.text(this, self ? "—" : (canConnect ? (hasLan ? "直连 ›" : "中继 ›") : "离线"),
                    13f, canConnect ? Ui.ACCENT : Ui.TEXT_FAINT);
            open.setTypeface(Ui.SANS_MED);
            open.setPadding(Ui.dp(this, 10), 0, 0, 0);
            row.addView(open);
            if (canConnect) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (hasLan) {
                            openControllerLan(lanIp, lanPort);
                        } else {
                            openController(relayHost, relayPort, relayCode);
                        }
                    }
                });
            }
            deviceBox.addView(row);
        }
        TextView tip = Ui.text(this, "点设备会把地址参数填进控制端，识别码（PIN）还是要问被控端", 11.5f, Ui.TEXT_FAINT);
        tip.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), 0, 0);
        deviceBox.addView(tip);
    }

    /** 局域网直连：把 IP + 端口填进控制端。 */
    private void openControllerLan(String lanIp, int lanPort) {
        Intent i = new Intent(this, ControllerActivity.class);
        i.putExtra("prefill", true);
        i.putExtra("ip", lanIp);
        i.putExtra("port", lanPort > 0 ? lanPort : 8899);
        startActivity(i);
    }

    private void openController(String relayHost, int relayPort, String relayCode) {
        if (relayHost == null || relayHost.length() == 0) {
            android.widget.Toast.makeText(this,
                    "这台设备没上报中继服务器地址（被控端要以中继模式启动）",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Intent i = new Intent(this, ControllerActivity.class);
        i.putExtra("prefill", true);
        i.putExtra("relay_host", relayHost);
        i.putExtra("relay_port", relayPort > 0 ? relayPort : 9000);
        i.putExtra("device_code", relayCode);
        startActivity(i);
    }

    /* ------------------------------ 工具 ------------------------------ */

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    private void setBusy(boolean b) {
        busy = b;
        if (submitBtn != null) {
            submitBtn.setEnabled(!b);
            submitBtn.setAlpha(b ? 0.5f : 1f);
        }
    }

    private void setStatus(String msg, int color) {
        if (statusText == null) return;
        statusText.setText(msg);
        statusText.setTextColor(color);
    }

    private static String text(Exception e) {
        String m = e.getMessage();
        return m == null || m.length() == 0 ? e.getClass().getSimpleName() : m;
    }
}
