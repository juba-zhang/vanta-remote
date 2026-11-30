package com.vanta.remote.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.vanta.remote.host.RootShell;
import com.vanta.remote.util.History;
import com.vanta.remote.util.Util;

/**
 * 首页：先选主控还是被控。
 *
 * 按《VANTA 安卓端 UI 设计稿》：
 *   两张大卡片二选一（主控端看别人 / 被控端被别人看，被控端标明需要 root）
 *   最近连接放在下面，点一下回填参数，长按删除
 */
public final class MainActivity extends Activity {

    private LinearLayout ipBox;
    private LinearLayout historyBox;
    private TextView rootText;
    private TextView acctTitle;
    private TextView acctSub;
    private View rootDot;
    private final BackTwice backTwice = new BackTwice();

    /* root 状态：0=未知 1=检测中 2=可用 3=不可用 */
    private static final int ROOT_UNKNOWN = 0;
    private static final int ROOT_CHECKING = 1;
    private static final int ROOT_OK = 2;
    private static final int ROOT_DENIED = 3;
    private int rootState = ROOT_UNKNOWN;
    private android.app.Dialog rootGate;
    private TextView rootGateMsg;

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

        /* ---------------- 头部 ---------------- */
        LinearLayout head = Ui.column(this);
        head.addView(Ui.kicker(this, "VANTA"));
        TextView title = Ui.hero(this, "远程控制");
        title.setPadding(0, Ui.dp(this, 4), 0, 0);
        head.addView(title);
        TextView sub = Ui.text(this, "两台手机装同一个 APK，一台看，一台被看", 12.5f, Ui.TEXT_DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 18));
        head.addView(sub);
        root.addView(head);

        /* ---------------- 账号入口 ---------------- */
        LinearLayout acctCard = Ui.card(this);
        LinearLayout acctRow = Ui.row(this);
        acctRow.setClickable(true);
        acctRow.setFocusable(true);
        acctRow.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        acctRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, AccountActivity.class));
            }
        });
        View acctDot = Ui.dot(this, Ui.ACCENT, 8);
        LinearLayout.LayoutParams dotLp = (LinearLayout.LayoutParams) acctDot.getLayoutParams();
        dotLp.gravity = Gravity.CENTER_VERTICAL;
        dotLp.rightMargin = Ui.dp(this, 10);
        acctRow.addView(acctDot);
        LinearLayout acctCol = Ui.column(this);
        acctCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        acctTitle = Ui.text(this, "未登录", 14.5f, Ui.TEXT);
        acctTitle.setTypeface(Ui.SANS_MED);
        acctCol.addView(acctTitle);
        acctSub = Ui.text(this, "登录后设备列表跟着账号走", 11.5f, Ui.TEXT_DIM);
        acctSub.setPadding(0, Ui.dp(this, 3), 0, 0);
        acctCol.addView(acctSub);
        acctRow.addView(acctCol);
        TextView acctGo = Ui.text(this, "管理 ›", 13f, Ui.ACCENT);
        acctGo.setTypeface(Ui.SANS_MED);
        acctGo.setPadding(Ui.dp(this, 8), 0, 0, 0);
        acctRow.addView(acctGo);
        acctCard.addView(acctRow);
        root.addView(acctCard);
        LinearLayout.LayoutParams acctCardLp = (LinearLayout.LayoutParams) acctCard.getLayoutParams();
        acctCardLp.bottomMargin = Ui.dp(this, 12);

        /* ---------------- 两张大卡片 ---------------- */
        root.addView(Ui.bigCard(this, "主控端", "看另一台手机的屏幕", "免 root", Ui.OK,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(MainActivity.this, ControllerActivity.class));
                    }
                }));
        root.addView(Ui.bigCard(this, "被控端", "把这台手机的屏幕交给别人看", "需 root", Ui.WARN,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requireRootThenEnterHost();
                    }
                }));

        /* ---------------- 最近连接 ---------------- */
        LinearLayout historyCard = Ui.card(this);
        LinearLayout historyHead = Ui.row(this);
        historyHead.addView(Ui.caption(this, "最近连接"));
        LinearLayout moreWrap = Ui.row(this);
        moreWrap.setGravity(Gravity.END);
        moreWrap.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView moreBtn = Ui.text(this, "全部 ›", 12.5f, Ui.ACCENT);
        moreBtn.setTypeface(Ui.SANS_MED);
        moreBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        moreBtn.setClickable(true);
        moreBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HistorySheet.show(MainActivity.this, new HistorySheet.Pick() {
                    @Override
                    public void onPick(History.Entry e) {
                        openController(e);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        refreshHistory();
                    }
                });
            }
        });
        moreWrap.addView(moreBtn);
        historyHead.addView(moreWrap);
        historyCard.addView(historyHead);

        historyBox = Ui.column(this);
        historyBox.setPadding(0, Ui.dp(this, 8), 0, 0);
        historyCard.addView(historyBox);
        root.addView(historyCard);

        /* ---------------- 本机状态 ---------------- */
        LinearLayout info = Ui.card(this);
        info.addView(Ui.cardTitle(this, "本机状态"));

        LinearLayout rowIp = Ui.row(this);
        rowIp.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        rowIp.addView(Ui.caption(this, "局域网地址"));
        ipBox = Ui.row(this);
        ipBox.setGravity(Gravity.END);
        ipBox.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowIp.addView(ipBox);
        info.addView(rowIp);

        LinearLayout rowRoot = Ui.row(this);
        rowRoot.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        rowRoot.addView(Ui.caption(this, "root 权限"));
        LinearLayout rootRight = Ui.row(this);
        rootRight.setGravity(Gravity.END);
        rootRight.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rootDot = Ui.dot(this, Ui.TEXT_FAINT, 7);
        ((LinearLayout.LayoutParams) rootDot.getLayoutParams()).rightMargin = Ui.dp(this, 6);
        rootRight.addView(rootDot);
        rootText = Ui.text(this, "检测中…", 13f, Ui.TEXT_DIM);
        rootRight.addView(rootText);
        rowRoot.addView(rootRight);
        info.addView(rowRoot);
        root.addView(info);

        TextView ver = Ui.faint(this, "VANTA v1.9 · 账号体系 / 局域网直连 / TLS 中继");
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        root.addView(ver);

        setContentView(scroll);
        checkRootAsync();
    }

    /** 被控端强制 root：没授权就不放行。 */
    private void requireRootThenEnterHost() {
        if (rootState == ROOT_OK) {
            startActivity(new Intent(this, HostActivity.class));
            return;
        }
        if (rootState == ROOT_CHECKING) {
            toastMsg("正在检测 root…");
            return;
        }
        rootState = ROOT_CHECKING;
        showRootGate();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = RootShell.available();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        rootState = ok ? ROOT_OK : ROOT_DENIED;
                        applyRootRow(ok);
                        if (ok) {
                            if (rootGate != null) {
                                rootGate.dismiss();
                                rootGate = null;
                            }
                            startActivity(new Intent(MainActivity.this, HostActivity.class));
                        } else if (rootGateMsg != null) {
                            rootGateMsg.setText("没有拿到 root。请在被控手机上允许 VANTA 的 root 请求"
                                    + "（KernelSU / Magisk 里点「允许」），然后点下面的「重新检测」。");
                            rootGateMsg.setTextColor(Ui.ERR);
                        }
                    }
                });
            }
        }, "fy-gate-root").start();
    }

    private void applyRootRow(boolean ok) {
        rootText.setText(ok ? "已获得" : "未获得");
        rootText.setTextColor(ok ? Ui.OK : Ui.ERR);
        rootDot.setBackground(dot(ok ? Ui.OK : Ui.ERR));
    }

    private void showRootGate() {
        LinearLayout box = Ui.column(this);
        rootGateMsg = Ui.text(this, "正在检测 root 权限…", 13f, Ui.TEXT_DIM);
        rootGateMsg.setLineSpacing(Ui.dp(this, 4), 1f);
        box.addView(rootGateMsg);
        TextView why = Ui.text(this, "被控端要用到：抓屏编码、多点触摸注入、虚拟屏（H.265）、系统声音采集、读取本机文件 —— 这些都必须 root。",
                12.5f, Ui.TEXT_FAINT);
        why.setPadding(0, Ui.dp(this, 12), 0, 0);
        box.addView(why);

        TextView retry = Ui.primaryButton(this, "重新检测", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rootState = ROOT_UNKNOWN;
                if (rootGateMsg != null) {
                    rootGateMsg.setText("正在检测 root 权限…");
                    rootGateMsg.setTextColor(Ui.TEXT_DIM);
                }
                requireRootThenEnterHost();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48));
        rlp.topMargin = Ui.dp(this, 16);
        box.addView(retry, rlp);

        TextView grant = Ui.secondaryButton(this, "去 root 管理器授权", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRootManager();
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48));
        glp.topMargin = Ui.dp(this, 10);
        box.addView(grant, glp);

        rootGate = Ui.sheet(this, "被控端需要 root", box);
        rootGate.show();
    }

    private void openRootManager() {
        String[] pkgs = {"me.weishu.kernelsu", "com.topjohnwu.magisk", "com.sauron.kernelsu",
                "com.kingroot.kinguser", "eu.chainfire.supersu"};
        for (String p : pkgs) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(p);
                if (i != null) {
                    startActivity(i);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        toastMsg("没找到 root 管理器，请手动在被控手机上授权");
    }

    private void toastMsg(final String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHistory();
        refreshAccount();
        ipBox.removeAllViews();
        java.util.List<String> ips = Util.localIps();
        if (ips.isEmpty()) {
            ipBox.addView(Ui.text(this, "未连接网络", 12.5f, Ui.TEXT_FAINT));
        } else {
            for (int i = 0; i < ips.size() && i < 2; i++) {
                TextView chip = Ui.mono(this, ips.get(i), 12f, Ui.ACCENT);
                LinearLayout.LayoutParams lp = Ui.lpWrap();
                lp.leftMargin = i == 0 ? 0 : Ui.dp(this, 6);
                ipBox.addView(chip, lp);
            }
        }
    }

    /** 首页账号行：显示登录状态与本机设备 / 验证码。 */
    private void refreshAccount() {
        if (acctTitle == null || acctSub == null) return;
        com.vanta.remote.util.AccountStore.Snapshot s =
                com.vanta.remote.util.AccountStore.load(this);
        if (s.loggedIn()) {
            acctTitle.setText(s.displayName());
            if (s.verifyCode != null && s.verifyCode.length() > 0) {
                acctSub.setText("被控验证码 " + s.verifyCode + "（账号设备）");
            } else {
                acctSub.setText("已登录 · 设备 " + (s.deviceId == null ? "" : s.deviceId));
            }
        } else {
            acctTitle.setText("未登录");
            acctSub.setText("登录后设备列表跟着账号走");
        }
    }

    /** 刷新「最近连接」列表（最多展示 3 条）。 */
    private void refreshHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        final java.util.List<History.Entry> list = History.load(this);
        if (list.isEmpty()) {
            TextView empty = Ui.text(this, "还没有记录 · 成功连接一次就会出现在这里", 12.5f, Ui.TEXT_FAINT);
            empty.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            historyBox.addView(empty);
            return;
        }
        int show = Math.min(3, list.size());
        for (int i = 0; i < show; i++) {
            final History.Entry e = list.get(i);
            LinearLayout row = Ui.row(this);
            row.setBackground(Ui.rowBackground(this));
            row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openController(e);
                }
            });
            // 长按删除单条
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    History.remove(MainActivity.this, e.key());
                    refreshHistory();
                    toastMsg("已删除这条记录");
                    return true;
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rlp);

            LinearLayout col = Ui.column(this);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView t = Ui.text(this, e.title(), 14f, Ui.TEXT);
            t.setTypeface(Ui.SANS_MED);
            col.addView(t);
            TextView s = Ui.text(this, e.subtitle(), 11.5f, Ui.TEXT_DIM);
            s.setPadding(0, Ui.dp(this, 3), 0, 0);
            col.addView(s);
            row.addView(col);

            TextView arrow = Ui.text(this, "›", 18f, Ui.TEXT_FAINT);
            arrow.setPadding(Ui.dp(this, 8), 0, 0, 0);
            row.addView(arrow);
            historyBox.addView(row);
        }
        if (list.size() > 3) {
            TextView more = Ui.text(this, "还有 " + (list.size() - 3) + " 条记录", 11.5f, Ui.TEXT_FAINT);
            more.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), 0, 0);
            historyBox.addView(more);
        }
    }

    /** 打开控制端并预填历史参数（不自动连接，PIN 可能已经变了）。 */
    private void openController(History.Entry e) {
        Intent i = new Intent(this, ControllerActivity.class);
        i.putExtra("prefill", true);
        i.putExtra("pin", e.pin == null ? "" : e.pin);
        if (History.MODE_RELAY.equals(e.mode)) {
            i.putExtra("relay_host", e.host);
            i.putExtra("relay_port", e.port);
            i.putExtra("device_code", e.deviceCode);
            i.putExtra("relay_tls", e.tls);
        } else {
            i.putExtra("ip", e.host);
            i.putExtra("port", e.port);
        }
        startActivity(i);
    }

    @Override
    public void onBackPressed() {
        if (backTwice.confirm(this, "再按一次返回退出 VANTA")) {
            super.onBackPressed();
        }
    }

    private void checkRootAsync() {
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = RootShell.available();
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        applyRootRow(ok);
                        if (ok) rootState = ROOT_OK;
                    }
                });
            }
        }, "fy-rootcheck").start();
    }

    private GradientDrawable dot(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }
}