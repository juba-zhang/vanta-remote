package com.vanta.remote.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.vanta.remote.net.FileSender;
import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;
import com.vanta.remote.util.History;
import com.vanta.remote.util.Util;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** 控制端：连接目标手机，显示画面并把触摸/按键/文字/文件回传。 */
public final class ControllerActivity extends Activity {

    private static final int KEYCODE_BACK = 4;
    private static final int KEYCODE_HOME = 3;
    private static final int KEYCODE_APP_SWITCH = 187;
    private static final int REQ_PICK_FILE = 1001;

    /** 画质档位：{标签, 副标题, 码率, 分频} */
    private static final String[][] QUALITY_PRESETS = {
            {"流畅", "2 Mbps · 原始分辨率", "2000000", "1"},
            {"标准", "4 Mbps · 原始分辨率", "4000000", "1"},
            {"高清", "8 Mbps · 原始分辨率（默认）", "8000000", "1"},
            {"极高", "16 Mbps · 原始分辨率", "16000000", "1"},
            {"省流", "3 Mbps · 半分辨率", "3000000", "2"},
            {"极省流", "2 Mbps · 1/3 分辨率", "2000000", "3"},
    };

    private FrameLayout root;
    private SurfaceView surface;
    private LinearLayout topBar;
    private LinearLayout connectPanel;
    private View scrim;
    private TextView statsText;
    private TextView statusText;
    private TextView logText;

    private LinearLayout seg;
    private LinearLayout lanGroup;
    private LinearLayout relayGroup;
    private EditText ipEdit;
    private EditText portEdit;
    private EditText pinEdit;
    private EditText relayHostEdit;
    private EditText relayPortEdit;
    private EditText deviceEdit;
    private android.widget.CheckBox tlsCheck;

    private VideoPlayer player;
    private AudioPlayer audioPlayer;
    /** JPEG 画面（对端是 PC 或没有硬件解码能力时） */
    private android.widget.ImageView jpegView;
    private final java.util.concurrent.ExecutorService jpegExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** JPEG 帧的原始尺寸 */
    private volatile int jpegW;
    private volatile int jpegH;
    private volatile int jpegCount;
    private volatile Link link;
    private volatile boolean connected;
    private int videoW;
    private int videoH;

    private long lastKeyReq;
    private long lastFrameAt;
    private int configSeq;
    private int videoFrames;

    private boolean relayMode;

    private final java.util.concurrent.ExecutorService sendExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Object touchLock = new Object();
    private byte[] pendingTouch;
    private boolean touchScheduled;

    private int qualityBitrate = 8000000;
    private int qualityDivisor = 1;
    /** 当前画面编码（0=H.264 1=H.265），用于 HEVC 解码失败时自动回退 */
    private int videoCodec = 0;
    private boolean codecFallbackSent;
    /** 音频开关（控制端） */
    private boolean audioWanted;

    /* ---- 反向拉文件 ---- */
    private Dialog fileSheet;
    private LinearLayout fileListBox;
    private TextView filePathText;
    private String browsePath = "";
    private java.io.FileOutputStream pullOut;
    private String pullName;
    private long pullSize;
    private long pullGot;
    private long pullStartedAt;

    /** 本次连接成功后要写入历史的记录 */
    private History.Entry pendingEntry;

    /** 二级返回 */
    private final BackTwice backTwice = new BackTwice();

    /** 弹层里实时刷新的剪贴板内容 */
    private TextView clipView;

    /** 未出画面时的居中提示 */
    private TextView placeholder;
    /** 工具条收起/展开按钮 */
    private TextView barToggle;
    private boolean barVisible = true;
    private final android.os.Handler autoHide = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hideBar = new Runnable() {
        @Override
        public void run() {
            setBarVisible(false);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.initTypefaces(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        loadQualityPref();

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surface = new SurfaceView(this);
        surface.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                player.attachSurface(holder.getSurface());
                applyAspect(videoW, videoH);
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                player.attachSurface(holder.getSurface());
                applyAspect(videoW, videoH);
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                player.detachSurface();
            }
        });
        surface.setClickable(true);
        surface.setFocusable(true);
        surface.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                sendTouch(event);
                return true;
            }
        });
        root.addView(surface);

        /* JPEG 画面层：默认隐藏，收到 JPEG 帧时显示 */
        jpegView = new android.widget.ImageView(this);
        jpegView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        jpegView.setBackgroundColor(Color.BLACK);
        jpegView.setVisibility(View.GONE);
        jpegView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                sendTouchJpeg(event);
                return true;
            }
        });
        root.addView(jpegView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        /* 顶部悬浮信息条：≋ 地址 · 画质 · fps */
        statsText = Ui.text(this, "", 11.5f, 0xE6F3EFE6);
        statsText.setTypeface(Ui.MONO);
        statsText.setBackground(Ui.ripple(0x22FFFFFF,
                Ui.stroked(0xCC171C24, 0x33F3EFE6, 1, 999, this)));
        statsText.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        FrameLayout.LayoutParams statLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        statLp.topMargin = Ui.dp(this, 16);
        root.addView(statsText, statLp);

        placeholder = Ui.text(this, "正在建立画面…", 14f, Ui.TEXT_FAINT);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setVisibility(View.GONE);
        root.addView(placeholder, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        buildTopBar();
        buildConnectPanel();
        setContentView(root);

        player = new VideoPlayer(new VideoPlayer.Listener() {
            @Override
            public void onVideoSize(final int w, final int h, final int rotation) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        applyAspect(w, h);
                    }
                });
            }

            @Override
            public void onStatus(final String msg) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (logText != null) logText.setText(msg);
                        if (msg != null && msg.contains("解码器不可用") && videoCodec == 1 && !codecFallbackSent) {
                            codecFallbackSent = true;
                            sendAsync(Proto.T_CODEC_REQ, new Link.W().i(Proto.CODEC_AVC).toByteArray());
                            if (logText != null) logText.setText("本机不支持 H.265 解码，已请求切回 H.264");
                        }
                    }
                });
            }
        });
        player.start();

        audioPlayer = new AudioPlayer(new AudioPlayer.Listener() {
            @Override
            public void onStatus(final String msg) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (logText != null) logText.setText(msg);
                    }
                });
            }
        });
        audioPlayer.start();

        final boolean prefill = getIntent().getBooleanExtra("prefill", false);

        String relayHostArg = getIntent().getStringExtra("relay_host");
        if (relayHostArg != null && relayHostArg.length() > 0) {
            String dev = getIntent().getStringExtra("device_code");
            String pinArg = getIntent().getStringExtra("pin");
            int rp = getIntent().getIntExtra("relay_port", 9000);
            boolean tls = getIntent().getBooleanExtra("relay_tls", false);
            setRelayMode(true);
            relayHostEdit.setText(relayHostArg);
            relayPortEdit.setText(String.valueOf(rp));
            deviceEdit.setText(dev == null ? "" : dev);
            tlsCheck.setChecked(tls);
            if (pinArg != null) pinEdit.setText(pinArg);
            if (prefill) {
                statusText.setText("已填入历史参数，核对 PIN 后点「连接」");
                statusText.setTextColor(Ui.ACCENT);
            } else {
                doConnectRelay(relayHostArg, rp, dev == null ? "" : dev, pinArg == null ? "" : pinArg, tls);
            }
        }

        String ip = getIntent().getStringExtra("ip");
        if (ip != null && ip.length() > 0) {
            ipEdit.setText(ip);
            portEdit.setText(String.valueOf(getIntent().getIntExtra("port", 8899)));
            String pin = getIntent().getStringExtra("pin");
            if (pin != null) pinEdit.setText(pin);
            if (prefill) {
                statusText.setText("已填入历史参数，核对 PIN 后点「连接」");
                statusText.setTextColor(Ui.ACCENT);
            } else {
                doConnect(ip, getIntent().getIntExtra("port", 8899), pin == null ? "" : pin);
            }
        }
    }

    /* ================= 浮动工具条 ================= */

    private void buildTopBar() {
        topBar = Ui.column(this);
        topBar.setVisibility(View.GONE);

        LinearLayout actionRow = Ui.row(this);
        actionRow.addView(iconTool("↩", "返回", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendKey(KEYCODE_BACK);
            }
        }));
        actionRow.addView(iconTool("⌂", "主页", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendKey(KEYCODE_HOME);
            }
        }));
        actionRow.addView(iconTool("▢", "最近", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendKey(KEYCODE_APP_SWITCH);
            }
        }));
        actionRow.addView(iconTool("✎", "文字", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTextSheet();
            }
        }));
        actionRow.addView(iconTool("⋯", "更多", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMoreSheet();
            }
        }));
        topBar.addView(actionRow);

        TextView disconnectBtn = Ui.dangerButton(this, "断开连接", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                disconnect();
                finish();
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(this, 10);
        topBar.addView(disconnectBtn, dlp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.leftMargin = Ui.dp(this, 14);
        lp.rightMargin = Ui.dp(this, 14);
        lp.bottomMargin = Ui.dp(this, 16);
        root.addView(topBar, lp);

        // 左上角圆形开关：收起/展开工具条，避免工具条长期挡住画面
        barToggle = Ui.text(this, "≡", 18f, Ui.TEXT);
        barToggle.setGravity(Gravity.CENTER);
        barToggle.setBackground(Ui.ripple(0x33FFFFFF,
                Ui.stroked(0xCC10161D, 0x33FFFFFF, 1, 999, this)));
        barToggle.setClickable(true);
        barToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBarVisible(!barVisible);
            }
        });
        int ts = Ui.dp(this, 42);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ts, ts,
                Gravity.TOP | Gravity.START);
        tlp.leftMargin = Ui.dp(this, 14);
        tlp.topMargin = Ui.dp(this, 14);
        barToggle.setVisibility(View.GONE);
        root.addView(barToggle, tlp);
    }

    /** 会话底栏的图标按钮（等分宽度）。 */
    private View iconTool(String glyph, String label, View.OnClickListener l) {
        LinearLayout b = Ui.iconButton(this, glyph, label, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = Ui.dp(this, 6);
        b.setLayoutParams(lp);
        return b;
    }
    /**
     * 工具条显示/隐藏（隐藏后画面顶部区域可正常触摸）。
     *
     * 关键：显示时必须同时把 visibility 设回 VISIBLE —— 只做 alpha 动画的话，
     * 之前被设成 INVISIBLE 的工具条永远回不来，按钮也就点不到了。
     */
    private void setBarVisible(boolean visible) {
        if (topBar == null) return;
        autoHide.removeCallbacks(hideBar);
        barVisible = visible;
        if (visible) {
            backTwice.reset();
            topBar.setVisibility(View.VISIBLE);
            topBar.setAlpha(0f);
            topBar.animate().alpha(1f).setDuration(160).start();
            autoHide.postDelayed(hideBar, 6000);
        } else {
            topBar.animate().alpha(0f).setDuration(160)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            topBar.setVisibility(View.INVISIBLE);
                        }
                    }).start();
        }
    }

    private void showToolbarWithAutoHide() {
        setBarVisible(true);
    }

    private TextView toolButton(String label, int color, View.OnClickListener l) {
        TextView t = Ui.text(this, label, 13f, color);
        t.setTypeface(Ui.SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 13), Ui.dp(this, 11), Ui.dp(this, 13), Ui.dp(this, 11));
        t.setBackground(Ui.ripple(0x33FFFFFF, Ui.solid(0x00000000, 999, this)));
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private void showMoreSheet() {
        LinearLayout box = Ui.column(this);
        final Dialog[] holder = new Dialog[1];
        box.addView(Ui.sheetItem(this, "剪贴板", "读取被控端剪贴板 / 写入文字", false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (holder[0] != null) holder[0].dismiss();
                        showClipboardSheet();
                    }
                }));
        box.addView(Ui.sheetItem(this, "发送文件", "把本机文件推送到被控端", false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (holder[0] != null) holder[0].dismiss();
                        pickFile();
                    }
                }));
        box.addView(Ui.sheetItem(this, "拉取文件", "浏览被控端目录并下载到本机", false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (holder[0] != null) holder[0].dismiss();
                        showFileSheet();
                    }
                }));
        box.addView(Ui.sheetItem(this, "画质 / 码率", "当前：" + curQualityLabel(), false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (holder[0] != null) holder[0].dismiss();
                        showQualitySheet();
                    }
                }));
        Dialog d = Ui.sheet(this, "更多操作", box);
        holder[0] = d;
        d.show();
    }

    /* ================= 连接面板 ================= */

    private void buildConnectPanel() {
        scrim = new View(this);
        scrim.setBackgroundColor(0xCC05080B);
        root.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        connectPanel = Ui.column(this);
        connectPanel.setBackground(Ui.stroked(Ui.SURFACE, Ui.STROKE, 1, 24, this));
        int pad = Ui.dp(this, 20);
        connectPanel.setPadding(pad, pad, pad, pad);

        connectPanel.addView(Ui.kicker(this, "VANTA"));
        TextView title = Ui.hero(this, "连接被控端");
        title.setPadding(0, Ui.dp(this, 4), 0, 0);
        connectPanel.addView(title);
        TextView sub = Ui.text(this, "填好地址和 PIN，点下面「连接」", 12.5f, Ui.TEXT_DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 16));
        connectPanel.addView(sub);

        seg = Ui.segmented(this, new String[]{"局域网直连", "公网中继"}, 0,
                new Ui.OnSegmentChanged() {
                    @Override
                    public void onChanged(int index) {
                        setRelayMode(index == 1);
                    }
                });
        connectPanel.addView(seg);

        lanGroup = Ui.column(this);
        lanGroup.setPadding(0, Ui.dp(this, 16), 0, 0);
        lanGroup.addView(Ui.caption(this, "地址"));
        ipEdit = Ui.input(this, "192.168.1.23");
        ipEdit.setText(pref("ip", ""));
        lanGroup.addView(ipEdit);

        LinearLayout lanPortRow = Ui.row(this);
        lanPortRow.setPadding(0, Ui.dp(this, 12), 0, 0);
        LinearLayout lanPortCol = Ui.column(this);
        lanPortCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        lanPortCol.addView(Ui.caption(this, "端口"));
        portEdit = Ui.input(this, "8899");
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(getSharedPreferences("fy", MODE_PRIVATE).getInt("port", 8899)));
        lanPortCol.addView(portEdit);
        lanPortRow.addView(lanPortCol);
        lanGroup.addView(lanPortRow);
        connectPanel.addView(lanGroup);

        relayGroup = Ui.column(this);
        relayGroup.setPadding(0, Ui.dp(this, 16), 0, 0);
        relayGroup.addView(Ui.caption(this, "中继地址"));
        relayHostEdit = Ui.input(this, "relay.example.com");
        relayHostEdit.setText(pref("relay_host", ""));
        relayGroup.addView(relayHostEdit);

        LinearLayout relayRow = Ui.row(this);
        relayRow.setPadding(0, Ui.dp(this, 12), 0, 0);
        LinearLayout relayPortCol = Ui.column(this);
        relayPortCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        relayPortCol.addView(Ui.caption(this, "端口"));
        relayPortEdit = Ui.input(this, "9000");
        relayPortEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        relayPortEdit.setText(String.valueOf(getSharedPreferences("fy", MODE_PRIVATE).getInt("relay_port", 9000)));
        relayPortCol.addView(relayPortEdit);
        relayRow.addView(relayPortCol);
        LinearLayout relayDevCol = Ui.column(this);
        relayDevCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        relayDevCol.addView(Ui.caption(this, "设备码"));
        deviceEdit = Ui.input(this, "6 位设备码");
        deviceEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        deviceEdit.setText(pref("device_code", ""));
        relayDevCol.addView(deviceEdit);
        LinearLayout.LayoutParams devlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        devlp.leftMargin = Ui.dp(this, 12);
        relayDevCol.setLayoutParams(devlp);
        relayRow.addView(relayDevCol);
        relayGroup.addView(relayRow);

        tlsCheck = new android.widget.CheckBox(this);
        tlsCheck.setText("使用 TLS 加密");
        tlsCheck.setTextColor(Ui.TEXT);
        tlsCheck.setTextSize(13f);
        tlsCheck.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        tlsCheck.setChecked(getSharedPreferences("fy", MODE_PRIVATE).getBoolean("relay_tls", true));
        tlsCheck.setPadding(0, Ui.dp(this, 12), 0, 0);
        relayGroup.addView(tlsCheck);
        connectPanel.addView(relayGroup);

        LinearLayout histRow = Ui.row(this);
        histRow.setGravity(Gravity.END);
        histRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        TextView histBtn = Ui.text(this, "从历史选择 ›", 12.5f, Ui.ACCENT);
        histBtn.setTypeface(Ui.SANS_MED);
        histBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        histBtn.setClickable(true);
        histBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HistorySheet.show(ControllerActivity.this, new HistorySheet.Pick() {
                    @Override
                    public void onPick(History.Entry e) {
                        applyHistory(e);
                    }
                }, null);
            }
        });
        histRow.addView(histBtn);
        connectPanel.addView(histRow);

        connectPanel.addView(Ui.caption(this, "PIN"));
        pinEdit = Ui.input(this, "被控端界面显示的 PIN");
        pinEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinEdit.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(8)});
        connectPanel.addView(pinEdit);

        TextView connect = Ui.primaryButton(this, "连接", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onConnectClick();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        clp.topMargin = Ui.dp(this, 8);
        connect.setLayoutParams(clp);
        connectPanel.addView(connect);

        statusText = Ui.text(this, "", 12.5f, Ui.WARN);
        statusText.setPadding(0, Ui.dp(this, 12), 0, 0);
        connectPanel.addView(statusText);

        logText = Ui.text(this, "", 11f, Ui.TEXT_FAINT);
        logText.setPadding(0, Ui.dp(this, 6), 0, 0);
        connectPanel.addView(logText);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        lp.leftMargin = Ui.dp(this, 18);
        lp.rightMargin = Ui.dp(this, 18);
        root.addView(connectPanel, lp);

        setRelayMode("relay".equals(pref("ctrl_mode", "lan")));
    }

    private void setRelayMode(boolean relay) {
        relayMode = relay;
        Ui.setSegmentSelected(seg, relay ? 1 : 0);
        lanGroup.setVisibility(relay ? View.GONE : View.VISIBLE);
        relayGroup.setVisibility(relay ? View.VISIBLE : View.GONE);
        getSharedPreferences("fy", MODE_PRIVATE).edit()
                .putString("ctrl_mode", relay ? "relay" : "lan").apply();
    }

    private String pref(String key, String def) {
        return getSharedPreferences("fy", MODE_PRIVATE).getString(key, def);
    }

    /** 把历史记录回填到表单（不自动连接：PIN 每次启动会变）。 */
    private void applyHistory(History.Entry e) {
        boolean relay = History.MODE_RELAY.equals(e.mode);
        setRelayMode(relay);
        if (relay) {
            relayHostEdit.setText(e.host);
            relayPortEdit.setText(String.valueOf(e.port));
            deviceEdit.setText(e.deviceCode);
            tlsCheck.setChecked(e.tls);
        } else {
            ipEdit.setText(e.host);
            portEdit.setText(String.valueOf(e.port));
        }
        if (e.pin != null) pinEdit.setText(e.pin);
        statusText.setText("已填入历史参数，PIN 请核对后点「连接」");
        statusText.setTextColor(Ui.ACCENT);
    }

    private void onConnectClick() {
        String pin = pinEdit.getText().toString().trim();
        if (relayMode) {
            String rh = relayHostEdit.getText().toString().trim();
            String dev = deviceEdit.getText().toString().trim();
            if (rh.length() == 0 || dev.length() == 0) {
                statusText.setText("请填写中继地址与设备码");
                statusText.setTextColor(Ui.ERR);
                return;
            }
            int rp;
            try {
                rp = Integer.parseInt(relayPortEdit.getText().toString().trim());
            } catch (Throwable t) {
                rp = 9000;
            }
            boolean tls = tlsCheck.isChecked();
            getSharedPreferences("fy", MODE_PRIVATE).edit()
                    .putString("relay_host", rh).putInt("relay_port", rp)
                    .putString("device_code", dev).putBoolean("relay_tls", tls).apply();
            doConnectRelay(rh, rp, dev, pin, tls);
            return;
        }
        String ip = ipEdit.getText().toString().trim();
        if (ip.length() == 0) {
            statusText.setText("请填写被控端 IP");
            statusText.setTextColor(Ui.ERR);
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portEdit.getText().toString().trim());
        } catch (Throwable t) {
            port = 8899;
        }
        getSharedPreferences("fy", MODE_PRIVATE).edit().putString("ip", ip).putInt("port", port).apply();
        doConnect(ip, port, pin);
    }

    /* ================= 画质 ================= */

    private void loadQualityPref() {
        qualityBitrate = getSharedPreferences("fy", MODE_PRIVATE).getInt("bitrate", 8000000);
        qualityDivisor = getSharedPreferences("fy", MODE_PRIVATE).getInt("divisor", 1);
    }

    private String curQualityLabel() {
        for (String[] p : QUALITY_PRESETS) {
            if (Integer.parseInt(p[2]) == qualityBitrate && Integer.parseInt(p[3]) == qualityDivisor) {
                return p[0] + " · " + p[1];
            }
        }
        return (qualityBitrate / 1000) + " Mbps";
    }

    private void showQualitySheet() {
        LinearLayout box = Ui.column(this);
        final Dialog[] holder = new Dialog[1];
        for (final String[] preset : QUALITY_PRESETS) {
            final int br = Integer.parseInt(preset[2]);
            final int dv = Integer.parseInt(preset[3]);
            boolean checked = br == qualityBitrate && dv == qualityDivisor;
            box.addView(Ui.sheetItem(this, (checked ? "✓ " : "") + preset[0], preset[1], checked,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            qualityBitrate = br;
                            qualityDivisor = dv;
                            getSharedPreferences("fy", MODE_PRIVATE).edit()
                                    .putInt("bitrate", br).putInt("divisor", dv).apply();
                            applyQuality();
                            if (holder[0] != null) holder[0].dismiss();
                        }
                    }));
        }
        box.addView(Ui.divider(this));
        box.addView(Ui.sheetItem(this, (videoCodec == 1 ? "✓ " : "") + "H.265 编码（更省带宽）",
                "需要被控端 root；不支持时自动回退 H.264", videoCodec == 1,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        sendAsync(Proto.T_CODEC_REQ, new Link.W().i(Proto.CODEC_HEVC).toByteArray());
                        toastOnUi("已请求 H.265 编码");
                        if (holder[0] != null) holder[0].dismiss();
                    }
                }));
        box.addView(Ui.sheetItem(this, (videoCodec == 0 ? "✓ " : "") + "H.264 编码（兼容性最好）",
                "所有设备都支持", videoCodec == 0,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        sendAsync(Proto.T_CODEC_REQ, new Link.W().i(Proto.CODEC_AVC).toByteArray());
                        toastOnUi("已请求 H.264 编码");
                        if (holder[0] != null) holder[0].dismiss();
                    }
                }));
        box.addView(Ui.divider(this));
        box.addView(Ui.sheetItem(this, (audioWanted ? "✓ " : "") + "转发被控端声音",
                "采集被控端系统声音（需 root）", audioWanted,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        audioWanted = !audioWanted;
                        sendAsync(Proto.T_AUDIO_ON, new Link.W().i(audioWanted ? 1 : 0).toByteArray());
                        toastOnUi(audioWanted ? "已请求音频转发" : "已关闭音频转发");
                        if (holder[0] != null) holder[0].dismiss();
                    }
                }));
        Dialog d = Ui.sheet(this, "画质 / 码率", box);
        holder[0] = d;
        d.show();
    }

    private void applyQuality() {
        if (link == null || !connected) return;
        Link.W w = new Link.W();
        w.i(qualityBitrate).i(qualityDivisor);
        sendAsync(Proto.T_QUALITY, w.toByteArray());
        toastOnUi("画质：" + curQualityLabel());
    }

    /* ================= 剪贴板 ================= */

    private void showClipboardSheet() {
        LinearLayout box = Ui.column(this);
        clipView = Ui.text(this, "（点下方按钮读取被控端剪贴板）", 13f, Ui.TEXT_DIM);
        clipView.setTextIsSelectable(true);
        clipView.setBackground(Ui.solid(0xFF0A0E13, 14, this));
        clipView.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        clipView.setMaxHeight(Ui.dp(this, 130));
        clipView.setVerticalScrollBarEnabled(true);
        box.addView(clipView);

        LinearLayout rowRead = Ui.row(this);
        rowRead.setPadding(0, Ui.dp(this, 12), 0, 0);
        rowRead.addView(Ui.secondaryButton(this, "读取被控端剪贴板", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (link == null || !connected) return;
                clipView.setText("读取中…");
                sendAsync(Proto.T_CLIP_GET, new byte[0]);
            }
        }));
        box.addView(rowRead);

        TextView div = Ui.caption(this, "写入被控端");
        div.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
        box.addView(div);

        final EditText input = Ui.input(this, "要写入被控端的文字");
        input.setSingleLine(false);
        input.setMinLines(2);
        box.addView(input);

        LinearLayout rowBtns = Ui.row(this);
        TextView paste = Ui.primaryButton(this, "写入并粘贴", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = input.getText().toString();
                if (link == null || !connected || text.length() == 0) return;
                Link.W w = new Link.W();
                w.utf(text);
                sendAsync(Proto.T_TEXT, w.toByteArray());
                toastOnUi("已发送");
            }
        });
        TextView setOnly = Ui.secondaryButton(this, "仅写入剪贴板", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = input.getText().toString();
                if (link == null || !connected || text.length() == 0) return;
                Link.W w = new Link.W();
                w.utf(text);
                sendAsync(Proto.T_CLIP_SET, w.toByteArray());
                toastOnUi("已写入剪贴板");
            }
        });
        LinearLayout.LayoutParams half1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        half1.rightMargin = Ui.dp(this, 6);
        paste.setLayoutParams(half1);
        setOnly.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        rowBtns.addView(paste);
        rowBtns.addView(setOnly);
        box.addView(rowBtns);

        Ui.sheet(this, "剪贴板", box).show();
    }

    /* ================= 文件 ================= */

    private void pickFile() {
        if (link == null || !connected) {
            toastOnUi("还没连接");
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK_FILE);
        } catch (Throwable t) {
            toastOnUi("无法打开文件选择器: " + t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_FILE || resultCode != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<Uri>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (!uris.isEmpty()) sendFiles(uris);
    }

    private void sendFiles(final List<Uri> uris) {
        sendExec.execute(new Runnable() {
            @Override
            public void run() {
                for (Uri uri : uris) {
                    final String name = queryName(uri);
                    long size = querySize(uri);
                    InputStream in = null;
                    try {
                        in = getContentResolver().openInputStream(uri);
                        if (in == null) {
                            toastOnUi("打不开文件: " + name);
                            continue;
                        }
                        toastOnUi("开始发送: " + name);
                        FileSender.send(link, name, in, size, new FileSender.Listener() {
                            @Override
                            public void onProgress(String n, long sent, long total) {
                                final int pct = (int) (sent * 100 / Math.max(1, total));
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        statsText.setText("发送 " + name + " " + pct + "%");
                                    }
                                });
                            }

                            @Override
                            public void onDone(String n, boolean ok, String msg) {
                                toastOnUi(ok ? ("发送完成: " + n) : ("发送失败: " + msg));
                            }
                        });
                    } catch (Throwable t) {
                        toastOnUi("发送失败: " + t);
                    } finally {
                        try {
                            if (in != null) in.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        });
    }

    private String queryName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && n.length() > 0) return n;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        String p = uri.getLastPathSegment();
        return p == null ? "file" : p;
    }

    private long querySize(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return -1;
    }

    private void toastOnUi(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(ControllerActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    /* ================= 文字输入 ================= */

    private void showTextSheet() {
        LinearLayout box = Ui.column(this);
        final EditText input = Ui.input(this, "要输入到被控端的文字");
        input.setSingleLine(false);
        input.setMinLines(2);
        box.addView(input);
        TextView send = Ui.primaryButton(this, "发送到被控端", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!connected) return;
                String text = input.getText().toString();
                if (text.length() == 0) return;
                Link.W w = new Link.W();
                w.utf(text);
                sendAsync(Proto.T_TEXT, w.toByteArray());
                toastOnUi("已发送");
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48));
        slp.topMargin = Ui.dp(this, 8);
        send.setLayoutParams(slp);
        box.addView(send);
        Ui.sheet(this, "发送文字", box).show();
    }

    /* ================= 连接逻辑 ================= */

    private void doConnect(final String ip, final int port, final String pin) {
        pendingEntry = new History.Entry();
        pendingEntry.mode = History.MODE_LAN;
        pendingEntry.host = ip;
        pendingEntry.port = port;
        pendingEntry.pin = pin;
        statusText.setText("正在连接 " + ip + ":" + port + " …");
        statusText.setTextColor(Ui.WARN);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Socket socket = null;
                try {
                    socket = new Socket();
                    socket.connect(new InetSocketAddress(ip, port), 8000);
                    socket.setTcpNoDelay(true);
                    completeHandshake(socket, pin, ip + ":" + port);
                } catch (final Throwable t) {
                    failConnect(t, socket);
                }
            }
        }, "fy-connect").start();
    }

    private void doConnectRelay(final String host, final int port, final String device,
                                final String pin, final boolean tls) {
        pendingEntry = new History.Entry();
        pendingEntry.mode = History.MODE_RELAY;
        pendingEntry.host = host;
        pendingEntry.port = port;
        pendingEntry.deviceCode = device;
        pendingEntry.tls = tls;
        pendingEntry.pin = pin;
        statusText.setText("正在连接中继 " + host + ":" + port + " …");
        statusText.setTextColor(Ui.WARN);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Socket socket = null;
                try {
                    String storedFp = getSharedPreferences("fy", MODE_PRIVATE)
                            .getString("relay_fp", null);
                    RelayClient.Opened o = RelayClient.open(host, port, tls, storedFp, 10000);
                    socket = o.socket;
                    if (o.fingerprint != null && storedFp == null) {
                        getSharedPreferences("fy", MODE_PRIVATE).edit()
                                .putString("relay_fp", o.fingerprint).apply();
                        android.util.Log.i("FYCtl", "已记住中继证书指纹: " + o.fingerprint);
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusText.setText("已连上中继，正在与设备配对…");
                        }
                    });
                    RelayClient.pair(socket, "ctrl", device, pin, Util.deviceName(), 20000);
                    completeHandshake(socket, pin, "中继 " + host);
                } catch (RelayClient.PinMismatchException e) {
                    handleFpMismatch(e, socket);
                } catch (final Throwable t) {
                    failConnect(t, socket);
                }
            }
        }, "fy-connect-relay").start();
    }

    private void completeHandshake(Socket socket, String pin, String label) throws IOException {
        Link l = new Link(socket);
        l.setTimeout(8000);
        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf(Util.deviceName()).utf(pin);
        l.send(Proto.T_HELLO, hello.toByteArray());
        Link.Frame f = l.read();
        if (f.type != Proto.T_HELLO_RESP) throw new IOException("握手响应异常: " + Proto.typeName(f.type));
        Link.R r = new Link.R(f.data);
        int status = r.i();
        final String device = r.utf();
        r.i();
        r.i();
        r.i();
        r.i();
        String msg = r.utf();
        if (status != Proto.ST_OK) {
            throw new IOException(Proto.statusName(status) + (msg.length() > 0 ? " · " + msg : ""));
        }
        l.setTimeout(0);
        link = l;
        connected = true;
        android.util.Log.i("FYCtl", "connected via " + label + " dev=" + device);
        if (pendingEntry != null) {
            pendingEntry.deviceName = device;
            pendingEntry.pin = pin;
            History.remember(ControllerActivity.this, pendingEntry);
        }
        final String where = label;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                hideConnectPanel();
                enterImmersive();
                statusText.setText("已连接 " + device);
                statsText.setText("已连接 · " + where);
                placeholder.setVisibility(View.VISIBLE);
                barToggle.setVisibility(View.VISIBLE);
            }
        });
        applyQuality();
        startKeepAlive(l);
        readLoop(l);
    }

    /**
     * 心跳保活：被控端要求控制端 30 秒内必须有消息，否则判定"无响应"并停止采集，
     * 控制端画面就卡在最后一帧。空闲时每 8 秒发一次 PING。
     */
    private void startKeepAlive(final Link l) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (connected && link == l) {
                    try {
                        Thread.sleep(8000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!connected || link != l) return;
                    try {
                        l.send(Proto.T_PING, new byte[0]);
                    } catch (Throwable e) {
                        return;
                    }
                }
            }
        }, "vanta-keepalive");
        t.setDaemon(true);
        t.start();
    }

    private void hideConnectPanel() {
        connectPanel.animate().alpha(0f).translationY(Ui.dp(this, 24)).setDuration(180)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        connectPanel.setVisibility(View.GONE);
                    }
                }).start();
        if (scrim != null) {
            scrim.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override
                public void run() {
                    scrim.setVisibility(View.GONE);
                }
            }).start();
        }
        showToolbarWithAutoHide();
    }

    private void showConnectPanel() {
        exitImmersive();
        connectPanel.setVisibility(View.VISIBLE);
        connectPanel.setAlpha(0f);
        connectPanel.setTranslationY(Ui.dp(this, 24));
        connectPanel.animate().alpha(1f).translationY(0f).setDuration(180).start();
        if (scrim != null) {
            scrim.setVisibility(View.VISIBLE);
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(180).start();
        }
        topBar.setVisibility(View.GONE);
        if (barToggle != null) barToggle.setVisibility(View.GONE);
        if (placeholder != null) placeholder.setVisibility(View.GONE);
    }

    private void failConnect(final Throwable t, Socket socket) {
        connected = false;
        android.util.Log.w("FYCtl", "connect failed", t);
        final String reason = t.getMessage() == null ? t.toString() : t.getMessage();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                exitImmersive();
                statusText.setText("连接失败：" + reason);
                statusText.setTextColor(Ui.ERR);
                showConnectPanel();
                statsText.setText("未连接");
            }
        });
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
    }

    private void handleFpMismatch(final RelayClient.PinMismatchException e, Socket socket) {
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusText.setText("中继证书指纹不匹配，已断开");
                statusText.setTextColor(Ui.ERR);
                showConnectPanel();
                final float dpi = getResources().getDisplayMetrics().density;
                LinearLayout box = Ui.column(ControllerActivity.this);
                box.addView(Ui.text(ControllerActivity.this,
                        "换过中继证书时会这样；也可能是有人在做中间人。", 13f, Ui.TEXT_DIM));
                TextView exp = Ui.mono(ControllerActivity.this, "已记住\n" + e.expected, 10.5f, Ui.TEXT_FAINT);
                exp.setPadding(0, (int) (12 * dpi), 0, 0);
                box.addView(exp);
                TextView act = Ui.mono(ControllerActivity.this, "服务器出示\n" + e.actual, 10.5f, Ui.WARN);
                act.setPadding(0, (int) (10 * dpi), 0, (int) (14 * dpi));
                box.addView(act);
                final Dialog d = Ui.sheet(ControllerActivity.this, "中继证书指纹不匹配", box);
                TextView trust = Ui.primaryButton(ControllerActivity.this, "信任新证书",
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                getSharedPreferences("fy", MODE_PRIVATE).edit()
                                        .putString("relay_fp", e.actual).apply();
                                statusText.setText("已更新指纹，请再点一次「连接」");
                                statusText.setTextColor(Ui.WARN);
                                d.dismiss();
                            }
                        });
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, (int) (48 * dpi));
                tlp.topMargin = (int) (8 * dpi);
                trust.setLayoutParams(tlp);
                box.addView(trust);
                d.show();
            }
        });
    }

    private void readLoop(Link l) throws IOException {
        while (connected) {
            Link.Frame f = l.read();
            Link.R r = new Link.R(f.data);
            switch (f.type) {
                case Proto.T_JPEG_FRAME: {
                    final int jw = r.i();
                    final int jh = r.i();
                    r.l();
                    final byte[] data = r.bytes();
                    jpegW = jw;
                    jpegH = jh;
                    if (++jpegCount % 30 == 0) {
                        android.util.Log.i("FYCtl", "JPEG 帧 " + jpegCount + " 张，最近 " + jw + "x" + jh
                                + "，" + (data.length / 1024) + " KB");
                    }
                    jpegExec.execute(new Runnable() {
                        @Override
                        public void run() {
                            final android.graphics.Bitmap bmp =
                                    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
                            if (bmp == null) return;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (jpegView == null) return;
                                    jpegView.setImageBitmap(bmp);
                                    jpegView.setVisibility(View.VISIBLE);
                                    if (placeholder != null) placeholder.setVisibility(View.GONE);
                                }
                            });
                        }
                    });
                    break;
                }
                case Proto.T_VIDEO_CONFIG: {
                    final int codec = r.i();
                    final int w = r.i();
                    final int h = r.i();
                    int rot = r.i();
                    byte[] sps = r.bytes();
                    byte[] pps = r.bytes();
                    if (jpegView != null) jpegView.setVisibility(View.GONE);
                    if (codec != videoCodec) codecFallbackSent = false;
                    videoCodec = codec;
                    videoW = w;
                    videoH = h;
                    player.config(codec, sps, pps, w, h, rot);
                    lastFrameAt = 0;
                    scheduleKeyframeCheck();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            applyAspect(w, h);
                        }
                    });
                    break;
                }
                case Proto.T_VIDEO_DATA: {
                    lastFrameAt = android.os.SystemClock.uptimeMillis();
                    if (videoFrames++ == 0) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (placeholder != null) placeholder.setVisibility(View.GONE);
                            }
                        });
                    }
                    long pts = r.l();
                    r.i();
                    byte[] au = r.bytes();
                    player.frame(au, pts);
                    break;
                }
                case Proto.T_STATS: {
                    final int fps = r.i();
                    final int kbps = r.i();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statsText.setText(videoW + "×" + videoH + " · " + fps + " fps · " + kbps + " kbps");
                        }
                    });
                    break;
                }
                case Proto.T_LOG: {
                    final String msg = r.utf();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            logText.setText(msg);
                        }
                    });
                    break;
                }
                case Proto.T_CLIP_DATA: {
                    final String text = r.utf();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (clipView != null) {
                                clipView.setText(text.length() == 0 ? "（被控端剪贴板为空）" : text);
                            }
                        }
                    });
                    break;
                }
                case Proto.T_AUDIO_CONFIG: {
                    final int sr = r.i();
                    final int ch = r.i();
                    byte[] asc = r.bytes();
                    if (audioPlayer != null) audioPlayer.config(sr, ch, asc);
                    break;
                }
                case Proto.T_AUDIO_DATA: {
                    long pts = r.l();
                    byte[] frame = r.bytes();
                    if (audioPlayer != null) audioPlayer.frame(frame, pts);
                    break;
                }
                case Proto.T_FILE_LIST_RESP: {
                    final String path = r.utf();
                    int n = r.i();
                    final java.util.List<String[]> rows = new java.util.ArrayList<String[]>(n);
                    for (int i = 0; i < n; i++) {
                        String name = r.utf();
                        long size = r.l();
                        boolean dir = (r.i() & 1) != 0;
                        rows.add(new String[]{name, String.valueOf(size), dir ? "1" : "0"});
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            fillFileList(path, rows);
                        }
                    });
                    break;
                }
                case Proto.T_FILE_PULL_BEGIN: {
                    final String name = r.utf();
                    final long size = r.l();
                    startPull(name, size);
                    break;
                }
                case Proto.T_FILE_PULL_CHUNK: {
                    // 裸字节块：长度就是帧长
                    writePullChunk(f.data);
                    break;
                }
                case Proto.T_FILE_PULL_END: {
                    finishPull(true, null);
                    break;
                }
                case Proto.T_FILE_PULL_ERR: {
                    final String msg = r.utf();
                    finishPull(false, msg);
                    break;
                }
                case Proto.T_BYE:
                    throw new IOException("被控端结束了会话");
                case Proto.T_PONG:
                    break;
                default:
                    break;
            }
        }
    }

    private void applyAspect(int w, int h) {
        if (w <= 0 || h <= 0) return;
        videoW = w;
        videoH = h;
        int cw = root.getWidth();
        int ch = root.getHeight();
        if (cw <= 0 || ch <= 0) {
            root.post(new Runnable() {
                @Override
                public void run() {
                    applyAspect(videoW, videoH);
                }
            });
            return;
        }
        float scale = Math.min(cw / (float) w, ch / (float) h);
        int vw = Math.max(1, (int) (w * scale));
        int vh = Math.max(1, (int) (h * scale));
        surface.setLayoutParams(new FrameLayout.LayoutParams(vw, vh, Gravity.CENTER));
        surface.requestLayout();
    }

    /* ================= 反向拉文件 ================= */

    /** 打开「被控端文件」浏览器（每次都从入口目录开始）。 */
    private void showFileSheet() {
        LinearLayout box = Ui.column(this);
        filePathText = Ui.text(this, "位置：/", 11.5f, Ui.TEXT_FAINT);
        filePathText.setTypeface(Ui.MONO);
        box.addView(filePathText);
        fileListBox = Ui.column(this);
        box.addView(fileListBox);
        fileSheet = Ui.sheet(this, "拉取被控端文件", box);
        fileSheet.show();
        browsePath = "";
        requestFileList("");
    }

    private void requestFileList(String path) {
        browsePath = path == null ? "" : path;
        if (fileListBox != null) {
            fileListBox.removeAllViews();
            fileListBox.addView(Ui.text(this, "加载中…", 13f, Ui.TEXT_DIM));
        }
        Link.W w = new Link.W();
        w.utf(browsePath);
        sendAsync(Proto.T_FILE_LIST_REQ, w.toByteArray());
    }

    /** 收到目录列表后重建界面：目录可点进去，文件可点下载。 */
    private void fillFileList(String path, java.util.List<String[]> rows) {
        if (fileListBox == null) return;
        fileListBox.removeAllViews();
        if (filePathText != null) {
            filePathText.setText("位置：" + (path == null || path.length() == 0 ? "/" : path));
        }
        if (!browsePath.isEmpty() || !(path == null ? "" : path).isEmpty()) {
            fileListBox.addView(Ui.sheetItem(this, "⬆ 返回上级", "回到上一层目录", false,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            String p = browsePath;
                            int idx = p.lastIndexOf('/');
                            requestFileList(idx <= 0 ? "" : p.substring(0, idx));
                        }
                    }));
        }
        if (rows.isEmpty()) {
            fileListBox.addView(Ui.text(this, "（这里是空的，或没有权限）", 13f, Ui.TEXT_FAINT));
            return;
        }
        final String base = browsePath;
        for (final String[] row : rows) {
            final String name = row[0];
            final long size = Long.parseLong(row[1]);
            final boolean dir = "1".equals(row[2]);
            String sub = dir ? "目录" : sizeText(size);
            fileListBox.addView(Ui.sheetItem(this, (dir ? "📁 " : "📄 ") + name, sub, false,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (dir) {
                                String next = base.endsWith("/") || base.isEmpty()
                                        ? base + name : base + "/" + name;
                                requestFileList(next);
                            } else {
                                String full = base.endsWith("/") || base.isEmpty()
                                        ? base + name : base + "/" + name;
                                startPullRequest(full);
                                toastOnUi("开始下载 " + name);
                            }
                        }
                    }));
        }
    }

    private static String sizeText(long size) {
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return (size / 1024) + " KB";
        if (size < 1024L * 1024 * 1024) return (size / 1024 / 1024) + " MB";
        return (size / 1024 / 1024 / 1024) + " GB";
    }

    private void startPullRequest(String fullPath) {
        Link.W w = new Link.W();
        w.utf(fullPath);
        sendAsync(Proto.T_FILE_PULL_REQ, w.toByteArray());
    }

    /** 被控端确认开始发文件：在控制端本机建文件。 */
    private void startPull(String name, long size) {
        try {
            java.io.File dir = getExternalFilesDir("Download");
            if (dir == null) dir = getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, name);
            int i = 1;
            while (out.exists()) {
                out = new java.io.File(dir, "(" + (i++) + ")" + name);
            }
            pullOut = new java.io.FileOutputStream(out);
            pullName = name;
            pullSize = size;
            pullGot = 0;
            pullStartedAt = System.currentTimeMillis();
            toastOnUi("正在接收 " + name);
        } catch (Throwable t) {
            pullOut = null;
            toastOnUi("建文件失败: " + t.getMessage());
        }
    }

    private void writePullChunk(byte[] chunk) {
        if (pullOut == null || chunk == null || chunk.length == 0) return;
        try {
            pullOut.write(chunk);
            pullGot += chunk.length;
        } catch (Throwable t) {
            try {
                pullOut.close();
            } catch (Throwable ignored) {
            }
            pullOut = null;
        }
    }

    private void finishPull(boolean ok, String err) {
        if (pullOut != null) {
            try {
                pullOut.close();
            } catch (Throwable ignored) {
            }
            pullOut = null;
        }
        if (!ok) {
            toastOnUi("下载失败: " + err);
            return;
        }
        long dt = Math.max(1, System.currentTimeMillis() - pullStartedAt);
        String speed = (pullGot / 1024) + " KB / " + dt + " ms";
        final String name = pullName;
        final long size = pullGot;
        try {
            java.io.File dir = getExternalFilesDir("Download");
            String path = dir == null ? "" : new java.io.File(dir, name == null ? "file" : name).getAbsolutePath();
            com.vanta.remote.util.FileHistory.add(this, name, path, size);
        } catch (Throwable ignored) {
        }
        toastOnUi("已保存 " + name + "（" + speed + "）");
        pullName = null;
        pullGot = 0;
    }
    /* ================= 输入回传 ================= */

    private void sendTouch(MotionEvent e) {
        Link l = link;
        if (l == null || !connected) return;
        int viewW = surface.getWidth();
        int viewH = surface.getHeight();
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return;
        float sx = videoW / (float) viewW;
        float sy = videoH / (float) viewH;

        int action = e.getActionMasked();
        int actionIndex = e.getActionIndex();
        boolean lifting = action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP;

        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (lifting && i == actionIndex) continue;
            n++;
        }
        Link.W w = new Link.W();
        w.i(n);
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (lifting && i == actionIndex) continue;
            float x = e.getX(i) * sx;
            float y = e.getY(i) * sy;
            if (x < 0) x = 0;
            if (y < 0) y = 0;
            if (x > videoW) x = videoW;
            if (y > videoH) y = videoH;
            w.i(e.getPointerId(i)).f(x).f(y);
        }
        queueTouch(w.toByteArray());
    }

    /** JPEG 画面是等比居中的，触摸坐标要减去黑边再换算。 */
    private void sendTouchJpeg(MotionEvent e) {
        Link l = link;
        if (l == null || !connected || jpegView == null || videoW <= 0 || videoH <= 0) return;
        int vw = jpegView.getWidth();
        int vh = jpegView.getHeight();
        if (vw <= 0 || vh <= 0) return;
        float sc = Math.min(vw / (float) videoW, vh / (float) videoH);
        float dw = videoW * sc;
        float dh = videoH * sc;
        float ox = (vw - dw) / 2f;
        float oy = (vh - dh) / 2f;

        int action = e.getActionMasked();
        int actionIndex = e.getActionIndex();
        boolean lifting = action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (lifting && i == actionIndex) continue;
            n++;
        }
        Link.W w = new Link.W();
        w.i(n);
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (lifting && i == actionIndex) continue;
            float x = (e.getX(i) - ox) / sc;
            float y = (e.getY(i) - oy) / sc;
            x = Math.max(0, Math.min(videoW, x));
            y = Math.max(0, Math.min(videoH, y));
            w.i(e.getPointerId(i)).f(x).f(y);
        }
        queueTouch(w.toByteArray());
    }

    private void queueTouch(byte[] payload) {
        synchronized (touchLock) {
            pendingTouch = payload;
            if (touchScheduled) return;
            touchScheduled = true;
        }
        sendExec.execute(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    byte[] p;
                    synchronized (touchLock) {
                        p = pendingTouch;
                        pendingTouch = null;
                        if (p == null) {
                            touchScheduled = false;
                            return;
                        }
                    }
                    Link l = link;
                    if (l == null || !connected) {
                        synchronized (touchLock) {
                            touchScheduled = false;
                        }
                        return;
                    }
                    try {
                        l.send(Proto.T_TOUCH, p);
                    } catch (IOException ex) {
                        synchronized (touchLock) {
                            touchScheduled = false;
                        }
                        return;
                    }
                }
            }
        });
    }

    private void sendAsync(final int type, final byte[] payload) {
        sendExec.execute(new Runnable() {
            @Override
            public void run() {
                Link l = link;
                if (l == null || !connected) return;
                try {
                    l.send(type, payload);
                } catch (IOException ex) {
                    android.util.Log.w("FYCtl", "sendAsync failed: " + ex);
                }
            }
        });
    }

    private void scheduleKeyframeCheck() {
        final int myConfig = ++configSeq;
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!connected || myConfig != configSeq) return;
                long now = android.os.SystemClock.uptimeMillis();
                if (lastFrameAt != 0 && now - lastFrameAt < 1500) return;
                if (now - lastKeyReq < 1500) return;
                lastKeyReq = now;
                android.util.Log.i("FYCtl", "请求关键帧");
                sendAsync(Proto.T_REQ_KEY, new byte[0]);
            }
        }, 1200);
    }

    private void sendKey(int keyCode) {
        if (link == null || !connected) return;
        Link.W down = new Link.W();
        down.i(keyCode).i(0);
        sendAsync(Proto.T_KEY, down.toByteArray());
        Link.W up = new Link.W();
        up.i(keyCode).i(1);
        sendAsync(Proto.T_KEY, up.toByteArray());
    }

    /**
     * 二级返回（防误触，固定两次）：
     *   第一次：顺手收起工具条 + 顶部提示「再按一次断开」，会话保持；
     *   第二次（3 秒内）：真正断开并退出。
     * 未连接时（连接面板）直接退出。
     */
    /* ================= 全屏（会话期间隐藏状态栏 / 导航栏） ================= */

    private boolean immersive;

    /**
     * 连上被控端后进入沉浸式全屏：隐藏状态栏与导航栏，画面顶到最上面。
     * 用户从边缘下拉/上划仍可临时唤出系统栏（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE）。
     */
    private void enterImmersive() {
        immersive = true;
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = w.getInsetsController();
            if (ic != null) {
                ic.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                ic.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    /** 断开/连接面板出现时恢复系统栏。 */
    private void exitImmersive() {
        immersive = false;
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = w.getInsetsController();
            if (ic != null) {
                ic.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_VISIBLE | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 从通知栏/最近任务回来、或有弹层抢焦点后，系统栏可能被重新显示：回到会话就再收起来
        if (hasFocus && immersive && connected) {
            enterImmersive();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (connected) enterImmersive();
        else exitImmersive();
    }
    @Override
    public void onBackPressed() {
        if (!connected) {
            super.onBackPressed();
            return;
        }
        if (backTwice.confirm(this, "再按一次返回即断开并退出")) {
            disconnect();
            super.onBackPressed();
            return;
        }
        // 第一次返回：收起工具条，让画面露出来
        if (barVisible || topBar.getVisibility() == View.VISIBLE) {
            setBarVisible(false);
        }
    }

    private void disconnect() {
        final Link l = link;
        link = null;
        connected = false;
        audioWanted = false;
        exitImmersive();
        if (audioPlayer != null) audioPlayer.stop();
        if (l == null) return;
        try {
            sendExec.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Link.W w = new Link.W();
                        w.i(0);
                        l.send(Proto.T_TOUCH, w.toByteArray());
                    } catch (Throwable ignored) {
                    }
                    try {
                        l.send(Proto.T_BYE, new byte[0]);
                    } catch (Throwable ignored) {
                    }
                    l.close();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        disconnect();
        try {
            sendExec.shutdown();
            sendExec.awaitTermination(300, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
        if (player != null) player.stop();
        super.onDestroy();
    }
}
