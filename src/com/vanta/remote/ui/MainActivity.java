package com.vanta.remote.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.vanta.remote.host.RootShell;
import com.vanta.remote.util.History;
import com.vanta.remote.util.Util;

/**
 * 首页：选角色（主控端 / 被控端）+ 最近连接 + 本机状态。
 *
 * 版式对齐 grok-workspace 的网页稿：
 *   顶部 VANTA 小标 + 「远程控制」大标题，右侧角色胶囊；
 *   主控端/被控端 胶囊分段；
 *   一张照片背景的 hero 卡（主控用 bg05、被控用 bg08），点它进入对应页面；
 *   最近连接列表（surface-2 行 + 金色 wifi 图标）。
 */
public final class MainActivity extends Activity {

    private static final int ROLE_CONTROL = 0;
    private static final int ROLE_HOST = 1;

    private int role = ROLE_CONTROL;

    private LinearLayout ipBox;
    private LinearLayout historyBox;
    private TextView rootText;
    private View rootDot;
    private TextView roleChip;
    private TextView kickerText;
    private TextView heroTitle;
    private FrameLayout heroBox;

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
        Ui.initTypefaces(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        LinearLayout root = Ui.column(this);
        int hpad = Ui.dp(this, 20);
        root.setPadding(hpad, Ui.dp(this, 24), hpad, Ui.dp(this, 20));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        /* ---------------- 头部 ---------------- */
        LinearLayout header = Ui.row(this);
        header.setLayoutParams(Ui.lpMatchWrap());
        header.setPadding(0, 0, 0, Ui.dp(this, 18));

        LinearLayout titles = Ui.column(this);
        titles.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        kickerText = Ui.kicker(this, "VANTA");
        titles.addView(kickerText);
        heroTitle = Ui.hero(this, "远程控制");
        heroTitle.setPadding(0, Ui.dp(this, 4), 0, 0);
        titles.addView(heroTitle);
        header.addView(titles);

        roleChip = Ui.text(this, "主控", 12f, Ui.TEXT_DIM);
        roleChip.setTypeface(Ui.SANS_MED);
        roleChip.setBackground(Ui.stroked(Ui.SURFACE, Ui.STROKE, 1, 999, this));
        roleChip.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        header.addView(roleChip);
        root.addView(header);

        /* ---------------- 角色分段 ---------------- */
        LinearLayout seg = Ui.segmented(this, new String[]{"主控端", "被控端"}, role,
                new Ui.OnSegmentChanged() {
                    @Override
                    public void onChanged(int index) {
                        role = index;
                        applyRole();
                    }
                });
        seg.setLayoutParams(Ui.lpMatchWrap());
        root.addView(seg);

        /* ---------------- 大图 hero 卡 ---------------- */
        heroBox = new FrameLayout(this);
        heroBox.setBackground(Ui.solid(0xFF0B0E12, Ui.CARD_RADIUS, this));
        heroBox.setClipToOutline(true);
        heroBox.setClickable(true);
        heroBox.setFocusable(true);
        heroBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRole();
            }
        });
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 208));
        heroLp.topMargin = Ui.dp(this, 14);
        root.addView(heroBox, heroLp);

        /* ---------------- 最近连接 ---------------- */
        LinearLayout historyCard = Ui.card(this);
        LinearLayout.LayoutParams hclp = (LinearLayout.LayoutParams) historyCard.getLayoutParams();
        hclp.topMargin = Ui.dp(this, 14);
        historyCard.setLayoutParams(hclp);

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
        historyBox.setPadding(0, Ui.dp(this, 10), 0, 0);
        historyCard.addView(historyBox);
        root.addView(historyCard);

        /* ---------------- 本机状态 ---------------- */
        LinearLayout info = Ui.card(this);
        info.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout rowIp = Ui.row(this);
        rowIp.addView(Ui.caption(this, "局域网地址"));
        ipBox = Ui.row(this);
        ipBox.setGravity(Gravity.END);
        ipBox.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowIp.addView(ipBox);
        info.addView(rowIp);

        LinearLayout rowRoot = Ui.row(this);
        rowRoot.setPadding(0, Ui.dp(this, 12), 0, 0);
        rowRoot.addView(Ui.caption(this, "root 权限"));
        LinearLayout rootRight = Ui.row(this);
        rootRight.setGravity(Gravity.END);
        rootRight.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rootDot = Ui.dot(this, Ui.TEXT_FAINT, 7);
        ((LinearLayout.LayoutParams) rootDot.getLayoutParams()).rightMargin = Ui.dp(this, 6);
        rootRight.addView(rootDot);
        rootText = Ui.text(this, "检测中…", 12.5f, Ui.TEXT_DIM);
        rootRight.addView(rootText);
        rowRoot.addView(rootRight);
        info.addView(rowRoot);
        root.addView(info);

        /* ---------------- 三步上手 ---------------- */
        LinearLayout tips = Ui.card(this);
        tips.addView(Ui.caption(this, "怎么开始"));
        String[] steps = {
                "两台手机装同一个 APK",
                "被控端启动服务并允许 root",
                "控制端填 IP＋PIN，或中继地址＋设备码"
        };
        for (String s : steps) {
            TextView tv = Ui.text(this, "· " + s, 12.5f, Ui.TEXT_DIM);
            tv.setPadding(0, Ui.dp(this, 9), 0, 0);
            tips.addView(tv);
        }
        root.addView(tips);

        TextView ver = Ui.faint(this, "VANTA v1.6 · 局域网直连 / TLS 中继");
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        root.addView(ver);

        setContentView(scroll);
        applyRole();
        checkRootAsync();
    }

    /** 切换主控 / 被控时更新 hero 卡文案与右上角胶囊。 */
    private void applyRole() {
        boolean host = role == ROLE_HOST;
        roleChip.setText(host ? "被控" : "主控");
        roleChip.setTextColor(host ? Ui.ACCENT : Ui.TEXT_DIM);
        roleChip.setBackground(Ui.stroked(host ? 0xFF2A2418 : Ui.SURFACE,
                host ? 0xFF4A3E28 : Ui.STROKE, 1, 999, this));

        // 重建 hero 内容：图片与文案都随角色变
        heroBox.removeAllViews();
        android.widget.ImageView img = new android.widget.ImageView(this);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        img.setImageResource(host ? com.vanta.remote.R.drawable.bg08 : com.vanta.remote.R.drawable.bg05);
        heroBox.addView(img, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        View scrim = new View(this);
        scrim.setBackgroundColor(0x8C000000);
        heroBox.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout col = Ui.column(this);
        int p = Ui.dp(this, 20);
        col.setPadding(p, Ui.dp(this, 78), p, p);
        col.addView(Ui.kicker(this, host ? "等待连接" : "发起连接"));
        TextView t = Ui.text(this, host ? "把这台手机交给别人看" : "看另一台手机的屏幕", 21f, Ui.TEXT);
        t.setTypeface(Ui.SANS_MED);
        t.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
        col.addView(t);
        TextView s = Ui.text(this,
                host ? "本机画面与触摸，被控端需 root 授权" : "局域网直连，或走公网中继",
                12.5f, 0xD9F3EFE6);
        col.addView(s);
        heroBox.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
    }

    /**
     * 进二级页面。被控端是「强制 root」：没拿到 root 就不放进去，
     * 因为抓屏 / 触摸注入 / 虚拟屏 / 音频 / 读文件全都要 root，没 root 进去也只会失败。
     */
    private void openRole() {
        if (role == ROLE_HOST) {
            requireRootThenEnterHost();
        } else {
            startActivity(new Intent(this, ControllerActivity.class));
        }
    }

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
                        rootText.setText(ok ? "可用" : "不可用");
                        rootText.setTextColor(ok ? Ui.OK : Ui.ERR);
                        rootDot.setBackground(dot(ok ? Ui.OK : Ui.ERR));
                        if (ok) {
                            if (rootGate != null) {
                                rootGate.dismiss();
                                rootGate = null;
                            }
                            startActivity(new Intent(MainActivity.this, HostActivity.class));
                        } else {
                            if (rootGateMsg != null) {
                                rootGateMsg.setText("没有拿到 root。请在被控手机上允许 VANTA 的 root 请求"
                                        + "（KernelSU / Magisk 里点「允许」），然后点下面的「重新检测」。");
                                rootGateMsg.setTextColor(Ui.ERR);
                            }
                        }
                    }
                });
            }
        }, "fy-gate-root").start();
    }

    /** 「被控端需要 root」说明弹层。 */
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
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 16);
        box.addView(retry, rlp);

        TextView grant = Ui.secondaryButton(this, "去 root 管理器授权", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRootManager();
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Ui.dp(this, 10);
        box.addView(grant, glp);

        rootGate = Ui.sheet(this, "被控端需要 root", box);
        rootGate.show();
    }

    /** 尽量打开 KernelSU / Magisk 管理器让用户去授权。 */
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
        ipBox.removeAllViews();
        java.util.List<String> ips = Util.localIps();
        if (ips.isEmpty()) {
            ipBox.addView(Ui.text(this, "未连接网络", 12.5f, Ui.TEXT_FAINT));
        } else {
            for (int i = 0; i < ips.size() && i < 2; i++) {
                TextView chip = Ui.mono(this, ips.get(i), 12f, Ui.ACCENT);
                chip.setBackground(Ui.chipBackground(this, Ui.ACCENT));
                chip.setPadding(Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4));
                LinearLayout.LayoutParams lp = Ui.lpWrap();
                lp.leftMargin = Ui.dp(this, 6);
                ipBox.addView(chip, lp);
            }
        }
    }

    /** 刷新「最近连接」列表（最多展示 3 条）。 */
    private void refreshHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        java.util.List<History.Entry> list = History.load(this);
        if (list.isEmpty()) {
            TextView empty = Ui.text(this, "还没有记录 · 成功连接一次就会出现在这里", 12.5f, Ui.TEXT_FAINT);
            empty.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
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
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openController(e);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(this, 8);
            row.setLayoutParams(rlp);

            LinearLayout col = Ui.column(this);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView t = Ui.text(this, e.title(), 14.5f, Ui.TEXT);
            t.setTypeface(Ui.SANS_MED);
            col.addView(t);
            TextView s = Ui.text(this, e.subtitle(), 12f, Ui.TEXT_DIM);
            s.setPadding(0, Ui.dp(this, 3), 0, 0);
            col.addView(s);
            row.addView(col);

            TextView wifi = Ui.text(this, "≋", 15f,
                    "relay".equals(e.mode) ? Ui.ACCENT_2 : Ui.ACCENT);
            wifi.setPadding(Ui.dp(this, 8), 0, 0, 0);
            row.addView(wifi);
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

    /** 首页二级返回：第一次提示，第二次才退出。 */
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
                        rootText.setText(ok ? "可用" : "不可用");
                        rootText.setTextColor(ok ? Ui.OK : Ui.ERR);
                        rootDot.setBackground(dot(ok ? Ui.OK : Ui.ERR));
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
