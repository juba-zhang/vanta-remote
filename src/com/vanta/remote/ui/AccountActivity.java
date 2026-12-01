package com.vanta.remote.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.vanta.remote.host.HostService;
import com.vanta.remote.net.AccountClient;
import com.vanta.remote.util.AccountStore;

import java.util.List;

/**
 * 账号页（对接统一账号服务）：
 *   未登录 → 用户名 / 密码，登录或注册
 *   已登录 → 账号信息 + 本机设备 ID / 验证码 + 设备列表（连接 / 改名 / 删除）
 *
 * 服务地址是 AccountClient.API_BASE 常量，界面里不给改。
 * 所有网络调用都在后台线程，结果回主线程刷新。
 */
public final class AccountActivity extends Activity {

    /** 允许抛受检异常的任务，给 runAsync 用 */
    private interface AcctTask {
        void run() throws Exception;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout contentBox;
    private LinearLayout deviceBox;
    private TextView statusText;
    private EditText usernameInput;
    private EditText passwordInput;
    private TextView submitBtn;
    private int mode = 0; // 0=登录 1=注册
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        LinearLayout root = Ui.column(this);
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

        TextView sub = Ui.text(this, "登录后设备列表跟着账号走 · " + AccountClient.API_BASE,
                12f, Ui.TEXT_DIM);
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
                        submitBtn.setText(index == 1 ? "注册并登录" : "登录");
                    }
                });
        card.addView(seg, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 12));
        card.addView(Ui.caption(this, "用户名"));
        usernameInput = Ui.input(this, "用户名");
        usernameInput.setSingleLine(true);
        if (s.username != null && s.username.length() > 0) usernameInput.setText(s.username);
        card.addView(usernameInput, Ui.lpMatchWrap());

        card.addView(Ui.space(this, 10));
        card.addView(Ui.caption(this, "密码"));
        passwordInput = Ui.input(this, "密码");
        passwordInput.setSingleLine(true);
        passwordInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(passwordInput, Ui.lpMatchWrap());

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

        TextView tip = Ui.faint(this, "token 有效期 7 天，登录状态保存在本机；服务地址是内置常量。");
        tip.setPadding(0, Ui.dp(this, 12), 0, 0);
        contentBox.addView(tip);
    }

    private void renderLoggedIn(final AccountStore.Snapshot s) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.cardTitle(this, "已登录"));

        TextView name = Ui.text(this, s.displayName(), 20f, Ui.TEXT);
        name.setTypeface(Ui.SANS_MED);
        name.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
        card.addView(name);

        card.addView(Ui.kvRow(this, "UID", s.uid == null || s.uid.isEmpty() ? "—" : s.uid));
        card.addView(Ui.kvRow(this, "登录有效期", remainText(s.remainSecs())));
        card.addView(Ui.kvRow(this, "本机设备 ID", s.deviceId == null || s.deviceId.isEmpty()
                ? AccountStore.ensureDeviceId(this) : s.deviceId));
        card.addView(Ui.kvRow(this, "被控验证码",
                s.verifyCode == null || s.verifyCode.isEmpty() ? "未上报" : s.verifyCode));

        card.addView(Ui.space(this, 10));
        final boolean running = HostService.isRunning();
        TextView hostBtn = Ui.primaryButton(this, running ? "停止被控" : "设为被控（显示验证码）",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleHost();
                    }
                });
        card.addView(hostBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));

        card.addView(Ui.space(this, 8));
        TextView logout = Ui.secondaryButton(this, "退出登录", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AccountStore.clear(AccountActivity.this);
                HostService.stopCurrent();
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
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(this, 12);
        contentBox.addView(devCard, dlp);

        doList();
    }

    /* ------------------------------ 动作 ------------------------------ */

    private void doSubmit() {
        if (busy) return;
        final String username = String.valueOf(usernameInput.getText()).trim();
        final String password = String.valueOf(passwordInput.getText());
        if (username.length() == 0) {
            toast("请填用户名");
            return;
        }
        if (password.length() < 6) {
            toast("密码至少 6 位");
            return;
        }
        setBusy(true);
        final int m = mode;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AccountClient.Resp r = m == 1
                            ? AccountClient.register(username, password)
                            : AccountClient.login(username, password);
                    String token = r.str("token");
                    String uid = r.uid();
                    if (token == null || token.length() == 0) {
                        throw new AccountClient.ApiException("服务没有返回 token");
                    }
                    AccountStore.saveLogin(AccountActivity.this, token, uid, username);
                    AccountStore.ensureDeviceId(AccountActivity.this);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            render();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            if (statusText != null) {
                                statusText.setText(text(e));
                                statusText.setTextColor(Ui.ERR);
                            }
                        }
                    });
                }
            }
        }, "vanta-acct-login").start();
    }

    /** 开关被控服务；被控服务里的心跳线程会把 PIN 换成账号下发的验证码 */
    private void toggleHost() {
        try {
            Intent i = new Intent(this, HostService.class);
            if (HostService.isRunning()) {
                i.setAction(HostService.ACTION_STOP);
                startService(i);
                HostService.stopCurrent();
                toast("已停止被控");
            } else {
                i.setAction(HostService.ACTION_START);
                i.putExtra(HostService.EXTRA_MODE, "lan");
                i.putExtra(HostService.EXTRA_PORT, com.vanta.remote.host.HostCore.DEFAULT_PORT);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
                toast("已开启被控，验证码稍后显示");
            }
        } catch (Throwable t) {
            toast("操作失败：" + t.getMessage());
        }
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                render();
            }
        }, 1500);
    }

    private void doList() {
        final AccountStore.Snapshot s = AccountStore.load(this);
        if (!s.loggedIn() || deviceBox == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<AccountClient.Device> list = AccountClient.devices(s.token);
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
                            if (statusText != null) {
                                statusText.setText(text(e));
                                statusText.setTextColor(Ui.ERR);
                            }
                        }
                    });
                }
            }
        }, "vanta-acct-list").start();
    }

    private void renderDevices(AccountStore.Snapshot me, List<AccountClient.Device> list) {
        if (deviceBox == null) return;
        deviceBox.removeAllViews();
        if (list.isEmpty()) {
            deviceBox.addView(Ui.text(this, "还没有设备 · 在被控的手机/电脑上打开 VANTA 并设为被控", 12.5f, Ui.TEXT_FAINT));
            return;
        }
        for (final AccountClient.Device d : list) {
            final boolean self = d.deviceId.equals(me.deviceId);
            LinearLayout row = Ui.row(this);
            row.setBackground(Ui.rowBackground(this));
            row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            row.setClickable(true);
            row.setFocusable(true);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rlp);

            View dot = Ui.dot(this, d.online ? Ui.OK : Ui.TEXT_FAINT, 8);
            LinearLayout.LayoutParams dotLp = (LinearLayout.LayoutParams) dot.getLayoutParams();
            dotLp.gravity = Gravity.CENTER_VERTICAL;
            dotLp.rightMargin = Ui.dp(this, 10);
            row.addView(dot);

            LinearLayout col = Ui.column(this);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView t = Ui.text(this, (d.name.isEmpty() ? d.deviceId : d.name) + (self ? "（本机）" : ""),
                    14.5f, Ui.TEXT);
            t.setTypeface(Ui.SANS_MED);
            col.addView(t);
            StringBuilder sub = new StringBuilder(d.online ? "在线" : "离线");
            sub.append(" · ").append(d.deviceId);
            if (d.verifyCode != null && d.verifyCode.length() > 0) sub.append(" · 验证码 ").append(d.verifyCode);
            TextView s2 = Ui.text(this, sub.toString(), 11.5f, Ui.TEXT_DIM);
            s2.setPadding(0, Ui.dp(this, 3), 0, 0);
            col.addView(s2);
            row.addView(col);

            TextView open = Ui.text(this, self ? "—" : "连接 ›", 13f, self ? Ui.TEXT_FAINT : Ui.ACCENT);
            open.setTypeface(Ui.SANS_MED);
            open.setPadding(Ui.dp(this, 10), 0, 0, 0);
            row.addView(open);

            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showDeviceMenu(d, self);
                    return true;
                }
            });
            if (!self) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        connectToDevice(d, "");
                    }
                });
            }
            deviceBox.addView(row);
        }
        TextView tip = Ui.text(this, "点设备先校验再连；长按可改名 / 删除", 11.5f, Ui.TEXT_FAINT);
        tip.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), 0, 0);
        deviceBox.addView(tip);
    }

    private void showDeviceMenu(final AccountClient.Device d, boolean self) {
        final String[] items = self ? new String[]{"重命名"} : new String[]{"重命名", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(d.name)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (which == 0) renameDevice(d);
                        else deleteDevice(d);
                    }
                })
                .show();
    }

    private void renameDevice(final AccountClient.Device d) {
        final EditText input = Ui.input(this, "新的设备名");
        input.setText(d.name);
        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        final String name = String.valueOf(input.getText()).trim();
                        if (name.length() == 0) return;
                        runAsync(new AcctTask() {
                            @Override
                            public void run() throws Exception {
                                AccountStore.Snapshot s = AccountStore.load(AccountActivity.this);
                                AccountClient.rename(s.token, d.deviceId, name);
                            }
                        }, "已改名");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void deleteDevice(final AccountClient.Device d) {
        new AlertDialog.Builder(this)
                .setTitle("删除设备")
                .setMessage("确认从账号里删除「" + (d.name.isEmpty() ? d.deviceId : d.name) + "」？")
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        runAsync(new AcctTask() {
                            @Override
                            public void run() throws Exception {
                                AccountStore.Snapshot s = AccountStore.load(AccountActivity.this);
                                AccountClient.delete(s.token, d.deviceId);
                            }
                        }, "已删除");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 先 lookup 校验（同账号免码），失败再让用户填 6 位验证码 */
    private void connectToDevice(final AccountClient.Device d, final String code) {
        final AccountStore.Snapshot s = AccountStore.load(this);
        if (!s.loggedIn()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AccountClient.lookup(s.token, d.deviceId, code);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            openController(d, code);
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (code.length() > 0) {
                                toast("校验失败：" + text(e));
                                return;
                            }
                            askCode(d);
                        }
                    });
                }
            }
        }, "vanta-acct-lookup").start();
    }

    private void askCode(final AccountClient.Device d) {
        final EditText input = Ui.input(this, "6 位验证码");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        if (d.verifyCode != null) input.setText(d.verifyCode);
        new AlertDialog.Builder(this)
                .setTitle("输入验证码")
                .setMessage("同账号免验证码；如果提示需要，请让对方报一下 6 位验证码")
                .setView(input)
                .setPositiveButton("连接", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String v = String.valueOf(input.getText()).replaceAll("\\D", "");
                        if (v.length() != 6) {
                            toast("验证码要 6 位数字");
                            return;
                        }
                        connectToDevice(d, v);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openController(AccountClient.Device d, String code) {
        android.content.SharedPreferences fy =
                getSharedPreferences("fy", MODE_PRIVATE);
        String relayHost = fy.getString("relay_host", "");
        int relayPort = fy.getInt("relay_port", 9000);
        boolean tls = fy.getBoolean("relay_tls", false);

        Intent i = new Intent(this, ControllerActivity.class);
        i.putExtra("prefill", true);
        i.putExtra("relay_host", relayHost);
        i.putExtra("relay_port", relayPort);
        i.putExtra("device_code", d.deviceId);
        i.putExtra("pin", code.length() > 0 ? code : (d.verifyCode == null ? "" : d.verifyCode));
        i.putExtra("relay_tls", tls);
        startActivity(i);
        if (relayHost == null || relayHost.length() == 0) {
            toast("还没配中继地址：控制端页里填一下中继服务器");
        }
    }

    /* ------------------------------ 工具 ------------------------------ */

    private void runAsync(final AcctTask work, final String okTip) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    work.run();
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            toast(okTip);
                            doList();
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            toast(text(e));
                        }
                    });
                }
            }
        }, "vanta-acct-op").start();
    }

    private static String remainText(long secs) {
        if (secs <= 0) return "已过期";
        long d = secs / 86400;
        long h = (secs % 86400) / 3600;
        if (d > 0) return d + " 天 " + h + " 小时";
        return Math.max(1, h) + " 小时";
    }

    private void setBusy(boolean b) {
        busy = b;
        if (submitBtn != null) {
            submitBtn.setEnabled(!b);
            submitBtn.setAlpha(b ? 0.5f : 1f);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private static String text(Exception e) {
        String m = e.getMessage();
        return m == null || m.length() == 0 ? e.getClass().getSimpleName() : m;
    }
}
