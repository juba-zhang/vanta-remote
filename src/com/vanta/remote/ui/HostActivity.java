package com.vanta.remote.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.vanta.remote.host.HostCore;
import com.vanta.remote.host.HostService;
import com.vanta.remote.host.RelayHost;
import com.vanta.remote.host.RootShell;
import com.vanta.remote.util.FileHistory;
import com.vanta.remote.util.History;
import com.vanta.remote.util.AccountStore;
import com.vanta.remote.util.Util;

/** 被控端界面：PIN / 设备码 / 传输方式 / 运行日志。 */
public final class HostActivity extends Activity {

    private TextView stateText;
    private TextView pinText;
    private TextView addrText;
    private TextView logText;
    private TextView toggle;
    private View stateDot;
    private LinearLayout seg;

    private LinearLayout lanBox;
    private LinearLayout relayBox;
    private EditText portEdit;
    private EditText pinEdit;
    private TextView pinTag;
    private TextView ttlText;
    private int ttlMin;

    /** 有效期档位：{标签, 分钟} */
    private static final String[][] TTL_PRESETS = {
            {"永久（不设置有效期）", "0"},
            {"5 分钟", "5"},
            {"30 分钟", "30"},
            {"1 小时", "60"},
            {"8 小时", "480"},
            {"24 小时", "1440"},
    };
    private EditText relayHostEdit;
    private EditText relayPortEdit;
    private EditText deviceEdit;
    private CheckBox oneTimeCheck;
    private CheckBox hevcCheck;
    private boolean audioEnabled = true;
    private TextView pinRemain;
    private TextView modeText;
    private TextView rootStateText;
    private LinearLayout rootRow;
    private CheckBox tlsCheck;
    private TextView fpText;

    private String pin;
    private boolean relayMode;
    private LinearLayout fileHistBox;
    private String lastFileSig;
    /** root 是否可用（被控端强制 root：不可用就整页盖住） */
    private volatile boolean rootOk = true;
    private View rootGateView;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateUi();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.initTypefaces(this);
        // 已登录时用账号里的验证码当 PIN：桌面端「我的设备 → 连接桌面」直接拿它以验证码连进来
        AccountStore.Snapshot acct0 = AccountStore.load(this);
        String acctPin = (acct0.token != null && acct0.token.length() > 0) ? acct0.verifyCode : "";
        pin = (acctPin != null && acctPin.length() == 6) ? acctPin : Util.randomPin(6);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);
        LinearLayout root = Ui.column(this);
        scroll.addView(root);
        installRootGate(scroll);

        int pad = Ui.dp(this, 18);

        /* ---------------- 顶部状态 ---------------- */
        LinearLayout head = Ui.column(this);
        head.setPadding(pad, Ui.dp(this, 20), pad, Ui.dp(this, 2));
        LinearLayout stateRow = Ui.row(this);
        stateDot = Ui.dot(this, Ui.WARN, 8);
        ((LinearLayout.LayoutParams) stateDot.getLayoutParams()).rightMargin = Ui.dp(this, 8);
        stateRow.addView(stateDot);
        stateText = Ui.text(this, "未启动", 13f, Ui.TEXT);
        stateText.setTypeface(Ui.SANS_MED);
        stateRow.addView(stateText);
        head.addView(stateRow);
        root.addView(head);

        LinearLayout body = Ui.column(this);
        body.setPadding(pad, Ui.dp(this, 0), pad, Ui.dp(this, 24));
        root.addView(body);

        /* ---------------- PIN 卡：大号等宽数字，点按复制 ---------------- */
        LinearLayout pinCard = Ui.card(this);
        pinCard.setClickable(true);
        pinCard.setFocusable(true);
        pinCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (HostCore.pinExpired) {
                    renewNow();
                } else {
                    copy(pinText.getText().toString(), "PIN 已复制");
                }
            }
        });
        pinCard.addView(Ui.caption(this, "PIN · 点按复制给控制端"));
        pinText = Ui.monoWide(this, "– – – – – –", 40f, Ui.ACCENT, 0.12f);
        pinText.setGravity(Gravity.CENTER);
        pinText.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        pinCard.addView(pinText);
        pinRemain = Ui.text(this, "", 12.5f, Ui.TEXT_DIM);
        pinRemain.setGravity(Gravity.CENTER);
        pinCard.addView(pinRemain);
        body.addView(pinCard);

        /* ---------------- 信息卡：地址 / 传输方式 / root / 声音 ---------------- */
        LinearLayout infoCard = Ui.card(this);
        infoCard.addView(Ui.cardTitle(this, "本机信息"));

        LinearLayout rowAddr = Ui.row(this);
        rowAddr.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView addrLabel = Ui.caption(this, "地址");
        addrLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowAddr.addView(addrLabel);
        addrText = Ui.mono(this, "—", 12.5f, Ui.TEXT);
        addrText.setGravity(Gravity.END);
        rowAddr.addView(addrText);
        infoCard.addView(rowAddr);

        LinearLayout rowMode = Ui.row(this);
        rowMode.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView modeLabel = Ui.caption(this, "传输方式");
        modeLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowMode.addView(modeLabel);
        modeText = Ui.text(this, "局域网直连", 13f, Ui.TEXT);
        modeText.setTypeface(Ui.SANS_MED);
        rowMode.addView(modeText);
        infoCard.addView(rowMode);

        LinearLayout rowRoot = Ui.row(this);
        rowRoot.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView rootLabel = Ui.caption(this, "root 权限");
        rootLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowRoot.addView(rootLabel);
        rootStateText = Ui.text(this, "检测中…", 13f, Ui.TEXT_DIM);
        rootStateText.setTypeface(Ui.SANS_MED);
        rootRow = rowRoot;
        rowRoot.addView(rootStateText);
        infoCard.addView(rowRoot);

        infoCard.addView(Ui.divider(this));
        infoCard.addView(Ui.switchRow(this, "允许控制端收听本机声音",
                "采集 REMOTE_SUBMIX，需要 root", getPrefs().getBoolean("audio_enabled", true),
                new Ui.OnSwitchChange() {
                    @Override
                    public void onChanged(boolean on) {
                        audioEnabled = on;
                        getPrefs().edit().putBoolean("audio_enabled", on).apply();
                    }
                }));
        body.addView(infoCard);
        /* ---------------- PIN 设置卡 ---------------- */
        LinearLayout status = Ui.card(this);
        status.addView(Ui.cardTitle(this, "PIN 与安全"));

        // ---- 自定义 PIN ----
        status.addView(Ui.divider(this));
        LinearLayout pinRow = Ui.row(this);
        TextView pinLabel = Ui.caption(this, "自定义 PIN");
        pinLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pinRow.addView(pinLabel);
        TextView pinRandom = Ui.text(this, "随机", 12.5f, Ui.ACCENT);
        pinRandom.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
        pinRandom.setClickable(true);
        pinRandom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pinEdit.setText("");
                pin = Util.randomPin(6);
                getPrefs().edit().remove("custom_pin").apply();
                updateUi();
                toast("已改为每次启动随机生成");
            }
        });
        pinRow.addView(pinRandom);
        status.addView(pinRow);

        pinEdit = Ui.input(this, "留空 = 每次启动随机生成");
        pinEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinEdit.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(8)});
        pinEdit.setText(getPrefs().getString("custom_pin", ""));
        pinEdit.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                // 输入即保存，避免用户填了 PIN 却没点启动导致没记住
                String v = s == null ? "" : s.toString().trim();
                if (v.length() == 0) {
                    getPrefs().edit().remove("custom_pin").apply();
                } else {
                    getPrefs().edit().putString("custom_pin", v).apply();
                }
                if (!HostCore.running) updateUi();
            }
        });
        LinearLayout.LayoutParams pelp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pelp.topMargin = Ui.dp(this, 10);
        pinEdit.setLayoutParams(pelp);
        status.addView(pinEdit);

        pinTag = Ui.text(this, "", 11f, Ui.TEXT_FAINT);
        pinTag.setPadding(0, Ui.dp(this, 6), 0, 0);
        status.addView(pinTag);

        // ---- PIN 有效期 ----
        LinearLayout ttlRow = Ui.row(this);
        ttlRow.setPadding(0, Ui.dp(this, 10), 0, 0);
        ttlRow.setClickable(true);
        ttlRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTtlSheet();
            }
        });
        TextView ttlLabel = Ui.caption(this, "PIN 有效期");
        ttlLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ttlRow.addView(ttlLabel);
        ttlText = Ui.text(this, "", 12.5f, Ui.ACCENT);
        ttlRow.addView(ttlText);
        TextView ttlArrow = Ui.text(this, " ›", 14f, Ui.TEXT_FAINT);
        ttlRow.addView(ttlArrow);
        status.addView(ttlRow);

        body.addView(status);

        /* ---------------- 传输方式 ---------------- */
        LinearLayout modeCard = Ui.card(this);
        modeCard.addView(Ui.cardTitle(this, "传输方式"));
        seg = Ui.segmented(this, new String[]{"局域网直连", "公网中继"}, 0,
                new Ui.OnSegmentChanged() {
                    @Override
                    public void onChanged(int index) {
                        setRelayMode(index == 1);
                    }
                });
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = Ui.dp(this, 14);
        seg.setLayoutParams(segLp);
        modeCard.addView(seg);

        // 局域网参数
        lanBox = Ui.column(this);
        lanBox.setPadding(0, Ui.dp(this, 16), 0, 0);
        lanBox.addView(Ui.caption(this, "监听端口"));
        portEdit = Ui.input(this, "8899");
        portEdit.setText(String.valueOf(getPrefs().getInt("port", HostCore.DEFAULT_PORT)));
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        lanBox.addView(portEdit);
        modeCard.addView(lanBox);

        // 中继参数
        relayBox = Ui.column(this);
        relayBox.setPadding(0, Ui.dp(this, 16), 0, 0);
        relayBox.addView(Ui.caption(this, "中继地址"));
        relayHostEdit = Ui.input(this, "relay.example.com");
        relayHostEdit.setText(getPrefs().getString("relay_host", ""));
        relayBox.addView(relayHostEdit);

        relayBox.addView(Ui.caption(this, "中继端口"));
        relayPortEdit = Ui.input(this, "9000");
        relayPortEdit.setText(String.valueOf(getPrefs().getInt("relay_port", 9000)));
        relayPortEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        relayBox.addView(relayPortEdit);

        relayBox.addView(Ui.caption(this, "设备码（控制端填同样的码）"));
        deviceEdit = Ui.input(this, "6 位数字");
        // 已登录时默认用账号里的设备 ID 当设备码：桌面端「我的设备 → 连接桌面」直接就能连上
        AccountStore.Snapshot acct = AccountStore.load(this);
        boolean acctLoggedIn = acct.token != null && acct.token.length() > 0;
        // 登录状态下设备码固定为账号设备 ID（桌面端「我的设备」才能直接连）；未登录才用本地随机码
        String defCode = acctLoggedIn
                ? AccountStore.ensureDeviceId(this)
                : getPrefs().getString("device_code", Util.randomPin(6));
        if (defCode == null || defCode.trim().length() == 0) {
            defCode = Util.randomPin(6);
        }
        deviceEdit.setText(defCode);
        deviceEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        relayBox.addView(deviceEdit);

        oneTimeCheck = new CheckBox(this);
        oneTimeCheck.setText("一次性设备码（连接成功一次就自动换新码）");
        oneTimeCheck.setTextColor(Ui.TEXT);
        oneTimeCheck.setTextSize(13f);
        oneTimeCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        oneTimeCheck.setChecked(getPrefs().getBoolean("one_time_code", false));
        oneTimeCheck.setPadding(0, Ui.dp(this, 4), 0, 0);
        relayBox.addView(oneTimeCheck);
        TextView otHint = Ui.text(this, "开着更安全：用过的码失效，控制端每次要重新看屏上的新码", 10.5f, Ui.TEXT_FAINT);
        otHint.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 4));
        relayBox.addView(otHint);

        tlsCheck = new CheckBox(this);
        tlsCheck.setText("使用 TLS 加密（建议开启）");
        tlsCheck.setTextColor(Ui.TEXT);
        tlsCheck.setTextSize(13f);
        tlsCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        tlsCheck.setChecked(getPrefs().getBoolean("relay_tls", true));
        tlsCheck.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        relayBox.addView(tlsCheck);

        fpText = Ui.text(this, "", 10.5f, Ui.TEXT_FAINT);
        fpText.setTypeface(Ui.MONO);
        fpText.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        relayBox.addView(fpText);

        TextView clearFp = Ui.secondaryButton(this, "清除已记住的中继证书指纹", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                RelayHost.clearFingerprint(HostActivity.this);
                updateFp();
            }
        });
        relayBox.addView(clearFp);
        modeCard.addView(relayBox);
        body.addView(modeCard);

        /* ---------------- 画面与声音 ---------------- */
        LinearLayout avCard = Ui.card(this);
        avCard.addView(Ui.caption(this, "画面"));

        hevcCheck = new CheckBox(this);
        hevcCheck.setText("H.265 编码（更省带宽，需要 root）");
        hevcCheck.setTextColor(Ui.TEXT);
        hevcCheck.setTextSize(13f);
        hevcCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        hevcCheck.setChecked(getPrefs().getBoolean("use_hevc", false));
        hevcCheck.setPadding(0, Ui.dp(this, 2), 0, 0);
        avCard.addView(hevcCheck);
        TextView hevcHint = Ui.text(this,
                "H.265 走根代理的虚拟屏采集；没有 H.265 编码器的机型会自动回退 H.264",
                10.5f, Ui.TEXT_FAINT);
        hevcHint.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 6));
        avCard.addView(hevcHint);




        body.addView(avCard);

        /* ---------------- 主按钮 ---------------- */
        toggle = Ui.primaryButton(this, "启动被控服务", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (HostCore.running) {
                    stopHost();
                } else {
                    startHost();
                }
            }
        });


        /* ---------------- 日志 ---------------- */
        LinearLayout logCard = Ui.card(this);
        logCard.addView(Ui.cardTitle(this, "运行日志"));
        TextView logPanel = Ui.mono(this, "", 10.5f, Ui.TEXT_DIM);
        logText = logPanel;
        logPanel.setLineSpacing(Ui.dp(this, 3), 1f);
        logPanel.setBackground(Ui.solid(0xFF0A0E13, 14, this));
        logPanel.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 150));
        llp.topMargin = Ui.dp(this, 14);
        logPanel.setLayoutParams(llp);
        logPanel.setVerticalScrollBarEnabled(true);
        logCard.addView(logPanel);
        body.addView(logCard);

        /* ---------------- 最近接收的文件 ---------------- */
        LinearLayout fileCard = Ui.card(this);
        LinearLayout fileHead = Ui.row(this);
        fileHead.addView(Ui.cardTitle(this, "最近接收的文件"));
        LinearLayout clearWrap = Ui.row(this);
        clearWrap.setGravity(Gravity.END);
        clearWrap.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView clearBtn = Ui.text(this, "清空", 12.5f, Ui.TEXT_DIM);
        clearBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        clearBtn.setClickable(true);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FileHistory.clear(HostActivity.this);
                lastFileSig = null;
                refreshFileHistory();
            }
        });
        clearWrap.addView(clearBtn);
        fileHead.addView(clearWrap);
        fileCard.addView(fileHead);
        fileHistBox = Ui.column(this);
        fileHistBox.setPadding(0, Ui.dp(this, 6), 0, 0);
        fileCard.addView(fileHistBox);
        body.addView(fileCard);

        TextView tips = Ui.text(this,
                "首次启动会弹 root 授权，请选择「允许」并勾选记住。\n"
                        + "服务运行期间可锁屏/切后台，通知栏常驻显示是否正在被控制。",
                11.5f, Ui.TEXT_FAINT);
        tips.setLineSpacing(Ui.dp(this, 4), 1f);
        body.addView(tips);

        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        tl.topMargin = Ui.dp(this, 10);
        toggle.setLayoutParams(tl);
        body.addView(toggle);

        ttlMin = getPrefs().getInt("pin_ttl_min", 0);
        // 服务运行中时以服务的实际设置为准，不要被本地偏好覆盖
        if (!HostCore.running) HostCore.pinTtlMin = ttlMin;
        relayMode = "relay".equals(getPrefs().getString("host_mode", "lan"));
        setRelayMode(relayMode);
    }

    private android.content.SharedPreferences getPrefs() {
        return getSharedPreferences("fy", MODE_PRIVATE);
    }

    private void setRelayMode(boolean relay) {
        relayMode = relay;
        Ui.setSegmentSelected(seg, relay ? 1 : 0);
        lanBox.setVisibility(relay ? View.GONE : View.VISIBLE);
        relayBox.setVisibility(relay ? View.VISIBLE : View.GONE);
        getPrefs().edit().putString("host_mode", relay ? "relay" : "lan").apply();
        updateFp();
        updateUi();
    }

    private void updateFp() {
        if (fpText == null) return;
        String fp = RelayHost.fingerprint(this);
        if (fp == null) {
            fpText.setText("尚未记录中继证书指纹（首次连接自动记住）");
        } else {
            fpText.setText("证书指纹\n" + fp);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    private void startHost() {
        if (!rootOk) {
            toast("未获得 root 权限，被控端无法启动");
            recheckRoot();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Throwable ignored) {
            }
        }
        HostCore.clearLogs();
        String custom = pinEdit.getText().toString().trim();
        if (custom.length() > 0) {
            if (custom.length() < 4 || custom.length() > 8 || !custom.matches("[0-9]+")) {
                toast("自定义 PIN 需为 4-8 位数字");
                return;
            }
            getPrefs().edit().putString("custom_pin", custom).apply();
            pin = custom;
        } else {
            getPrefs().edit().remove("custom_pin").apply();
            if (pin == null || pin.length() == 0) {
                AccountStore.Snapshot acct2 = AccountStore.load(this);
                if (acct2.token != null && acct2.token.length() > 0 && acct2.verifyCode != null && acct2.verifyCode.length() == 6) {
                    pin = acct2.verifyCode;
                } else {
                    pin = Util.randomPin(6);
                }
            }
        }
        int port = parsePort(portEdit, HostCore.DEFAULT_PORT);
        int relayPort = parsePort(relayPortEdit, 9000);
        String relayHost = relayHostEdit.getText().toString().trim();
        String device = deviceEdit.getText().toString().trim();
        boolean tls = tlsCheck.isChecked();
        boolean oneTime = oneTimeCheck == null || oneTimeCheck.isChecked();
        boolean useHevc = hevcCheck != null && hevcCheck.isChecked();
        boolean audioEnabled = this.audioEnabled;

        getPrefs().edit()
                .putInt("port", port)
                .putString("relay_host", relayHost)
                .putInt("relay_port", relayPort)
                .putString("device_code", device)
                .putBoolean("relay_tls", tls)
                .putBoolean("one_time_code", oneTime)
                .putBoolean("use_hevc", useHevc)
                .putBoolean("audio_enabled", audioEnabled)
                .putString("host_mode", relayMode ? "relay" : "lan")
                .apply();

        if (relayMode && (relayHost.length() == 0 || device.length() == 0)) {
            Toast.makeText(this, "请填写中继地址与设备码", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_START);
        i.putExtra(HostService.EXTRA_PIN, effectivePin());
        i.putExtra(HostService.EXTRA_PORT, port);
        i.putExtra(HostService.EXTRA_MODE, relayMode ? "relay" : "lan");
        i.putExtra(HostService.EXTRA_RELAY_HOST, relayHost);
        i.putExtra(HostService.EXTRA_RELAY_PORT, relayPort);
        i.putExtra(HostService.EXTRA_DEVICE, device);
        i.putExtra(HostService.EXTRA_TLS, tls);
        i.putExtra(HostService.EXTRA_TTL_MIN, ttlMin);
        i.putExtra(HostService.EXTRA_ONETIME, oneTime);
        i.putExtra(HostService.EXTRA_CODEC, useHevc ? com.vanta.remote.net.Proto.CODEC_HEVC
                : com.vanta.remote.net.Proto.CODEC_AVC);
        i.putExtra(HostService.EXTRA_AUDIO, audioEnabled);
        HostCore.deviceCode = device;
        HostCore.oneTimeCode = oneTime;
        HostCore.codec = useHevc ? com.vanta.remote.net.Proto.CODEC_HEVC
                : com.vanta.remote.net.Proto.CODEC_AVC;
        HostCore.audioEnabled = audioEnabled;
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    /** 当前会使用的 PIN：填了自定义就用它，否则用本次启动随机生成的。 */
    private String effectivePin() {
        String custom = pinEdit == null ? "" : pinEdit.getText().toString().trim();
        if (custom.length() > 0) return custom;
        return pin;
    }

    /** 有效期选择弹层。 */
    private void showTtlSheet() {
        LinearLayout box = Ui.column(this);
        final Dialog[] holder = new Dialog[1];
        for (final String[] preset : TTL_PRESETS) {
            final int min = Integer.parseInt(preset[1]);
            boolean checked = min == ttlMin;
            box.addView(Ui.sheetItem(this, (checked ? "✓ " : "") + preset[0],
                    min == 0 ? "PIN 一直有效，直到你手动停止服务"
                            : "从启动服务算起，到时自动失效", checked,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            ttlMin = min;
                            HostCore.pinTtlMin = min;
                            getPrefs().edit().putInt("pin_ttl_min", min).apply();
                            if (holder[0] != null) holder[0].dismiss();
                            if (HostCore.running) {
                                toast("已保存，重启被控服务后按新有效期生效");
                            }
                            updateUi();
                        }
                    }));
        }
        Dialog d = Ui.sheet(this, "PIN 有效期", box);
        holder[0] = d;
        d.show();
    }

    /** 过期后手动重新生效（自定义 PIN 走这条）。 */
    private void renewNow() {
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_START);
        i.putExtra(HostService.EXTRA_RENEW, true);
        i.putExtra(HostService.EXTRA_PIN, effectivePin());
        i.putExtra(HostService.EXTRA_PORT, parsePort(portEdit, HostCore.DEFAULT_PORT));
        i.putExtra(HostService.EXTRA_MODE, relayMode ? "relay" : "lan");
        i.putExtra(HostService.EXTRA_RELAY_HOST, relayHostEdit.getText().toString().trim());
        i.putExtra(HostService.EXTRA_RELAY_PORT, parsePort(relayPortEdit, 9000));
        i.putExtra(HostService.EXTRA_DEVICE, deviceEdit.getText().toString().trim());
        i.putExtra(HostService.EXTRA_TLS, tlsCheck.isChecked());
        i.putExtra(HostService.EXTRA_TTL_MIN, ttlMin);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        toast("PIN 已重新生效");
        handler.postDelayed(refresh, 300);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int parsePort(EditText e, int def) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return (v > 0 && v < 65536) ? v : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private void stopHost() {
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_STOP);
        startService(i);
        HostService.stopCurrent();
    }

    private void copy(String text, String toast) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("vanta", text));
            Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    /* ================= 强制 root 门禁 ================= */

    /** 被控端所有能力都要 root；没 root 就把整页盖住，只留「重新检测 / 返回」。 */
    private void installRootGate(ScrollView content) {
        FrameLayout shellView = new FrameLayout(this);
        shellView.setBackgroundColor(Ui.BG);
        shellView.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rootGateView = buildRootGate();
        rootGateView.setVisibility(View.GONE);
        shellView.addView(rootGateView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(shellView);
        recheckRoot();
    }

    private View buildRootGate() {
        Ui.initTypefaces(this);
        LinearLayout box = Ui.column(this);
        box.setBackgroundColor(Ui.BG);
        box.setGravity(Gravity.CENTER);
        int p = Ui.dp(this, 26);
        box.setPadding(p, p, p, p);

        TextView k = Ui.kicker(this, "VANTA · 被控端");
        k.setGravity(Gravity.CENTER);
        box.addView(k);

        TextView title = Ui.text(this, "需要 root 权限", 26f, Ui.TEXT);
        title.setTypeface(Ui.SANS_MED);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(title);

        TextView desc = Ui.text(this,
                "这台手机没拿到 root，被控端用不了。\n"
                        + "抓屏编码、触摸注入、虚拟屏（H.265）、系统声音、读取本机文件，全都依赖 root。\n\n"
                        + "请在被控手机上允许 VANTA 的 root 请求（KernelSU / Magisk 弹窗点「允许」），"
                        + "然后点下面的按钮重新检测。",
                13f, Ui.TEXT_DIM);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(Ui.dp(this, 5), 1f);
        desc.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 8));
        box.addView(desc);

        TextView retry = Ui.primaryButton(this, "重新检测 root", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                recheckRoot();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 18);
        box.addView(retry, rlp);

        TextView back = Ui.secondaryButton(this, "返回首页", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 10);
        box.addView(back, blp);

        return box;
    }

    /** 重新检测 root：可用就收起门禁，不可用就继续保持盖住。 */
    private void recheckRoot() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = RootShell.available();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        rootOk = ok;
                        if (rootGateView != null) {
                            rootGateView.setVisibility(ok ? View.GONE : View.VISIBLE);
                        }
                    }
                });
            }
        }, "fy-host-root").start();
    }
    private void updateUi() {
        boolean running = HostCore.running;
        int dotColor;
        String state;
        if (running && HostCore.clientConnected) {
            state = "正在被控制";
            dotColor = Ui.OK;
        } else if (running) {
            state = relayMode ? "已登记中继 · 等待接入" : "运行中 · 等待连接";
            dotColor = Ui.ACCENT;
        } else {
            state = "未启动";
            dotColor = Ui.WARN;
        }
        stateText.setText(state);
        stateDot.setBackground(circle(dotColor));
        // 底部主按钮：未启动=蓝色实心启动；运行中=红色描边停止（设计稿）
        if (running) {
            toggle.setText("停止被控服务");
            toggle.setTextColor(Ui.ERR);
            toggle.setBackground(Ui.dangerButtonBackground(this));
        } else {
            toggle.setText("启动被控服务");
            toggle.setTextColor(Ui.ACCENT_FG);
            toggle.setBackground(Ui.primaryButtonBackground(this));
        }
        String shownPin = running && HostCore.pin.length() > 0 ? HostCore.pin : effectivePin();
        pinText.setText(shownPin);
        // PIN 下方：剩余时间
        if (pinRemain != null) {
            int eff = HostCore.running && HostCore.pinTtlMin >= 0 ? HostCore.pinTtlMin : ttlMin;
            if (HostCore.pinExpired) {
                pinRemain.setText("PIN 已过期 · 点按 PIN 重新生效");
                pinRemain.setTextColor(Ui.ERR);
            } else if (eff <= 0) {
                pinRemain.setText("无有效期限制");
                pinRemain.setTextColor(Ui.TEXT_FAINT);
            } else if (HostCore.running && HostCore.pinExpiresAt > 0) {
                long left = Math.max(0, HostCore.pinExpiresAt - System.currentTimeMillis());
                pinRemain.setText(String.format(java.util.Locale.US, "剩余 %d:%02d · 到时自动更换新 PIN",
                        left / 60000, (left % 60000) / 1000));
                pinRemain.setTextColor(left < 60000 ? Ui.WARN : Ui.TEXT_DIM);
            } else {
                pinRemain.setText(eff + " 分钟后过期（启动后生效）");
                pinRemain.setTextColor(Ui.TEXT_FAINT);
            }
        }
        int effTtl = HostCore.running && HostCore.pinTtlMin >= 0 ? HostCore.pinTtlMin : ttlMin;
        if (ttlText != null) {
            if (HostCore.pinExpired) {
                ttlText.setText("已过期 · 点按 PIN 重新生效");
                ttlText.setTextColor(Ui.ERR);
            } else if (effTtl <= 0) {
                ttlText.setText("永久");
                ttlText.setTextColor(Ui.TEXT_DIM);
            } else if (HostCore.running && HostCore.pinExpiresAt > 0) {
                long left = HostCore.pinExpiresAt - System.currentTimeMillis();
                if (left < 0) left = 0;
                long m = left / 60000;
                long sec = (left % 60000) / 1000;
                ttlText.setText(String.format(java.util.Locale.US, "剩余 %d:%02d", m, sec));
                ttlText.setTextColor(left < 60000 ? Ui.WARN : Ui.ACCENT);
            } else {
                ttlText.setText(effTtl + " 分钟（启动后生效）");
                ttlText.setTextColor(Ui.TEXT_DIM);
            }
        }
        if (HostCore.pinExpired) {
            pinText.setTextColor(Ui.ERR);
        } else {
            pinText.setTextColor(Ui.ACCENT);
        }

        String custom = pinEdit == null ? "" : pinEdit.getText().toString().trim();
        if (custom.length() > 0) {
            pinTag.setText("来源：自定义 PIN（固定不变）· 改回「随机」更安全");
            pinTag.setTextColor(Ui.WARN);
        } else {
            pinTag.setText("来源：每次启动随机生成（更安全）");
            pinTag.setTextColor(Ui.TEXT_FAINT);
        }

        if (relayMode) {
            if (running && HostCore.deviceCode != null && HostCore.deviceCode.length() > 0
                    && !deviceEdit.hasFocus()) {
                deviceEdit.setText(HostCore.deviceCode);
            }
            addrText.setText((running ? HostCore.deviceCode : deviceEdit.getText().toString()));
        } else {
            java.util.List<String> ips = Util.localIps();
            String ip = ips.isEmpty() ? "未连接 Wi-Fi" : ips.get(0);
            addrText.setText(ip + ":" + (running ? HostCore.port : parsePort(portEdit, HostCore.DEFAULT_PORT)));
        }
        if (modeText != null) {
            modeText.setText(relayMode
                    ? ("公网中继" + (tlsCheck.isChecked() ? " · TLS" : " · 明文"))
                    : "局域网直连");
        }
        if (rootStateText != null) {
            rootStateText.setText(rootOk ? "已获得" : "未获得");
            rootStateText.setTextColor(rootOk ? Ui.OK : Ui.ERR);
        }
        logText.setText(HostCore.logText());
        refreshFileHistory();
        updateFp();
    }

    /** 刷新接收文件历史（有变化才重建视图）。 */
    private void refreshFileHistory() {
        if (fileHistBox == null) return;
        java.util.List<FileHistory.Entry> list = FileHistory.load(this);
        String sig = list.size() + "|" + (list.isEmpty() ? 0 : list.get(0).at);
        if (sig.equals(lastFileSig)) return;
        lastFileSig = sig;
        fileHistBox.removeAllViews();
        if (list.isEmpty()) {
            TextView empty = Ui.text(this, "还没有收到文件 · 控制端「更多 → 发送文件」可推送", 12.5f, Ui.TEXT_FAINT);
            empty.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
            fileHistBox.addView(empty);
            return;
        }
        int show = Math.min(4, list.size());
        for (int i = 0; i < show; i++) {
            final FileHistory.Entry e = list.get(i);
            LinearLayout row = Ui.row(this);
            row.setBackground(Ui.ripple(0x22FFFFFF, Ui.solid(0x00000000, 10, this)));
            row.setPadding(Ui.dp(this, 8), Ui.dp(this, 9), Ui.dp(this, 8), Ui.dp(this, 9));
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copy(e.path, "已复制文件路径");
                }
            });
            LinearLayout col = Ui.column(this);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView t = Ui.text(this, e.name, 13.5f, Ui.TEXT);
            t.setMaxLines(1);
            t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            col.addView(t);
            TextView s = Ui.text(this, e.sizeText() + " · 点按复制路径", 10.5f, Ui.TEXT_FAINT);
            s.setPadding(0, Ui.dp(this, 2), 0, 0);
            col.addView(s);
            row.addView(col);
            TextView when = Ui.text(this, History.when(e.at), 10.5f, Ui.TEXT_FAINT);
            row.addView(when);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Ui.dp(this, 2);
            row.setLayoutParams(rlp);
            fileHistBox.addView(row);
        }
    }

    private GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }
}
