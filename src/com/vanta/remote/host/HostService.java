package com.vanta.remote.host;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.vanta.remote.net.AccountClient;
import com.vanta.remote.ui.HostActivity;
import com.vanta.remote.util.AccountStore;

/**
 * 被控端前台服务。
 *
 * 两种传输模式：
 *  - 局域网：直接在本地端口监听，控制端直连；
 *  - 中继：主动连公网中继登记设备码，由中继把控制端接进来（跨网用）。
 *
 * 两种模式下会话层代码完全相同（Session 只认一条已建立的 Socket）。
 *
 * 必须前台运行：Android 8+ 后台服务会被杀，而抓屏/注入需要长期稳定。
 * 通知栏常驻是刻意的——被控端用户随时能看到「正在被远程控制」。
 */
public final class HostService extends Service implements PinGate {

    public static final String ACTION_START = "com.vanta.remote.HOST_START";
    public static final String ACTION_STOP = "com.vanta.remote.HOST_STOP";
    public static final String EXTRA_PIN = "pin";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_MODE = "mode";          // lan | relay
    public static final String EXTRA_RELAY_HOST = "relay_host";
    public static final String EXTRA_RELAY_PORT = "relay_port";
    public static final String EXTRA_DEVICE = "device_code";
    public static final String EXTRA_TLS = "relay_tls";
    public static final String EXTRA_BITRATE = "bitrate";
    /** PIN 有效期（分钟，0=永久） */
    public static final String EXTRA_TTL_MIN = "pin_ttl_min";
    /** 重新生效：重置有效期；随机模式下顺便换新 PIN */
    public static final String EXTRA_RENEW = "renew";
    /** 一次性设备码：每次连接成功后自动换新码（中继模式） */
    public static final String EXTRA_ONETIME = "one_time_code";
    /** 画面编码：0=H.264 1=H.265（走根代理时才有效） */
    public static final String EXTRA_CODEC = "codec";
    /** 是否允许把系统声音转给控制端 */
    public static final String EXTRA_AUDIO = "audio_enabled";

    private static final String CHANNEL_ID = "fy_host";
    private static final int NOTIFICATION_ID = 1001;

    private static HostServer server;
    private static RelayHost relay;

    private String pin = "";
    private int port = HostCore.DEFAULT_PORT;
    private int ttlMin;
    private Thread ttlThread;
    private volatile String relayHostCached;
    private volatile int relayPortCached;
    private volatile String deviceCached;
    private volatile boolean tlsCached;
    private String mode = "lan";
    private int bitrate;
    private Thread notifThread;
    private Thread acctThread;

    public static boolean isRunning() {
        return server != null || relay != null;
    }

    /** 仅用于 Activity 侧读取当前实例（同进程）。 */
    public static void stopCurrent() {
        if (server != null) {
            server.stop();
            server = null;
        }
        if (relay != null) {
            relay.stop();
            relay = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopAll();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            String p = intent.getStringExtra(EXTRA_PIN);
            if (p != null && p.length() > 0) pin = p;
            port = intent.getIntExtra(EXTRA_PORT, HostCore.DEFAULT_PORT);
            String m = intent.getStringExtra(EXTRA_MODE);
            if (m != null) mode = m;
            bitrate = intent.getIntExtra(EXTRA_BITRATE, 0);
            HostCore.codec = intent.getIntExtra(EXTRA_CODEC, HostCore.codec);
            HostCore.audioEnabled = intent.getBooleanExtra(EXTRA_AUDIO, HostCore.audioEnabled);
            ttlMin = intent.getIntExtra(EXTRA_TTL_MIN, 0);
            HostCore.pinTtlMin = ttlMin;
            if (intent.getBooleanExtra(EXTRA_RENEW, false)) {
                renewPin();
            } else if (ttlMin > 0) {
                HostCore.pinExpiresAt = System.currentTimeMillis() + ttlMin * 60000L;
                HostCore.pinExpired = false;
            } else {
                HostCore.pinExpiresAt = 0;
                HostCore.pinExpired = false;
            }
            if ("relay".equals(mode)) {
                String dev = intent.getStringExtra(EXTRA_DEVICE);
                if (dev != null) HostCore.deviceCode = dev;
                HostCore.oneTimeCode = intent.getBooleanExtra(EXTRA_ONETIME, HostCore.oneTimeCode);
                startRelay(intent.getStringExtra(EXTRA_RELAY_HOST),
                        intent.getIntExtra(EXTRA_RELAY_PORT, 9000),
                        dev,
                        intent.getBooleanExtra(EXTRA_TLS, true));
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification("等待控制端连接…"));
        if (!"relay".equals(mode) && server == null) {
            startServer();
        }
        startNotificationLoop();
        startTtlWatcher();
        startAccountHeartbeat();
        if (HostCore.pinTtlMin > 0) {
            HostCore.log("PIN 有效期 " + HostCore.pinTtlMin + " 分钟"
                    + (HostCore.pinExpired ? "（当前已过期）" : ""));
        }
        return START_STICKY;
    }

    /* ---------------- PinGate ---------------- */

    @Override
    public String currentPin() {
        return pin;
    }

    @Override
    public boolean expired() {
        return HostCore.pinExpired;
    }

    /** 重新生效：自定义 PIN 解锁并重置计时；随机 PIN 直接换一个新的。 */
    private synchronized void renewPin() {
        boolean custom = !customPinFromPrefs().isEmpty();
        if (!custom) {
            pin = com.vanta.remote.util.Util.randomPin(6);
            HostCore.log("已生成新 PIN: " + pin);
        } else {
            pin = customPinFromPrefs();
        }
        HostCore.log("PIN 已重新生效: " + pin
                + (ttlMin > 0 ? "（有效期 " + ttlMin + " 分钟）" : "（永久）"));
        HostCore.pin = pin;
        HostCore.pinExpired = false;
        HostCore.pinExpiresAt = ttlMin > 0 ? System.currentTimeMillis() + ttlMin * 60000L : 0;
        if (relayHostCached != null) {
            // 中继侧登记的是旧 PIN，需要重新登记
            restartRelay();
        }
        HostCore.notifyChanged();
    }

    private String customPinFromPrefs() {
        return getSharedPreferences("fy", MODE_PRIVATE).getString("custom_pin", "");
    }

    private void startTtlWatcher() {
        if (ttlThread != null) return;
        ttlThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (isRunning()) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    long exp = HostCore.pinExpiresAt;
                    if (exp <= 0) continue;
                    if (System.currentTimeMillis() < exp) continue;
                    if (HostCore.pinExpired) continue;
                    boolean custom = !customPinFromPrefs().isEmpty();
                    if (custom) {
                        HostCore.pinExpired = true;
                        HostCore.log("自定义 PIN 已过期，已停止接受新连接（点按 PIN 可重新生效）");
                        HostCore.notifyChanged();
                    } else {
                        HostCore.log("PIN 有效期到，自动更换新 PIN");
                        renewPin();
                    }
                }
            }
        }, "fy-pin-ttl");
        ttlThread.setDaemon(true);
        ttlThread.start();
    }

    private void restartRelay() {
        String h = relayHostCached;
        int p = relayPortCached;
        String d = HostCore.deviceCode != null && HostCore.deviceCode.length() > 0
                ? HostCore.deviceCode : deviceCached;
        boolean t = tlsCached;
        if (relay != null) {
            relay.stop();
            relay = null;
        }
        if (h != null && d != null) startRelay(h, p, d, t);
    }

    private void startServer() {
        try {
            HostServer s = new HostServer(this, this, port);
            s.start();
            server = s;
        } catch (Throwable t) {
            HostCore.log("启动失败: " + t);
            HostCore.lastError = String.valueOf(t);
            stopForeground(true);
            stopSelf();
        }
    }

    private void startRelay(String relayHost, int relayPort, String device, boolean tls) {
        if (relay != null) return;
        if (relayHost == null || relayHost.trim().length() == 0 || device == null || device.length() == 0) {
            HostCore.log("中继参数不完整：需要中继地址与设备码");
            return;
        }
        relayHostCached = relayHost.trim();
        relayPortCached = relayPort;
        deviceCached = device;
        tlsCached = tls;
        RelayHost r = new RelayHost(this, pin, relayHost.trim(), relayPort, tls, device,
                new RelayHost.Log() {
                    @Override
                    public void log(String s) {
                        HostCore.log(s);
                    }
                });
        r.start();
        relay = r;
    }

    private void startNotificationLoop() {
        if (notifThread != null) return;
        notifThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (isRunning()) {
                    try {
                        String text;
                        if (HostCore.clientConnected) {
                            text = "正在被控制: " + HostCore.clientInfo;
                        } else if ("relay".equals(mode)) {
                            text = "中继模式 · 设备码 " + (HostCore.deviceCode == null ? "?" : HostCore.deviceCode)
                                    + " · PIN " + (HostCore.pin.isEmpty() ? "(无)" : HostCore.pin);
                        } else if (HostCore.pinExpired) {
                            text = "PIN 已过期 · 回到应用可重新生成";
                        } else {
                            text = "PIN " + (HostCore.pin.isEmpty() ? "(无)" : HostCore.pin)
                                    + " · 端口 " + HostCore.port + " · 等待连接"
                                    + (HostCore.pinExpiresAt > 0 ? " · 限时" : "");
                        }
                        NotificationManager nm =
                                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                        nm.notify(NOTIFICATION_ID, buildNotification(text));
                    } catch (Throwable ignored) {
                    }
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "fy-notif");
        notifThread.setDaemon(true);
        notifThread.start();
    }

    private void stopAll() {
        if (acctThread != null) {
            acctThread.interrupt();
            acctThread = null;
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        if (relay != null) {
            relay.stop();
            relay = null;
        }
        RootShell.get().close();
        HostCore.running = false;
        HostCore.clientConnected = false;
        HostCore.notifyChanged();
    }

    /**
     * 账号心跳：本机作为被控端在线时，每 20 秒向账号服务上报一次，
     * 同时把中继设备码与中继服务器地址带上去，控制端就不用互抄了。
     * 没登录 / 没绑定设备时这个线程什么都不做。
     */
    private void startAccountHeartbeat() {
        if (acctThread != null) return;
        acctThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (isRunning()) {
                    try {
                        AccountStore.Snapshot s = AccountStore.load(HostService.this);
                        if (s.loggedIn() && s.hasDevice()) {
                            String code = HostCore.deviceCode != null && HostCore.deviceCode.length() > 0
                                    ? HostCore.deviceCode : pin;
                            String lanIp = firstLanIp();
                            int lanPort = "lan".equals(mode) ? HostCore.port : 0;
                            AccountClient.heartbeat(s.server, s.deviceId, s.deviceSecret,
                                    code, relayHostCached, relayPortCached, lanIp, lanPort);
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        Thread.sleep(20000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "vanta-acct-hb");
        acctThread.setDaemon(true);
        acctThread.start();
    }

    /** 上报给账号服务的局域网地址：优先 192.168 / 10 / 172 段，跳过回环。 */
    private static String firstLanIp() {
        try {
            for (String ip : com.vanta.remote.util.Util.localIps()) {
                if (ip == null) continue;
                if (ip.startsWith("127.") || ip.contains(":")) continue;
                if (ip.startsWith("192.168.") || ip.startsWith("10.")
                        || ip.startsWith("172.")) {
                    return ip;
                }
            }
            java.util.List<String> all = com.vanta.remote.util.Util.localIps();
            for (String ip : all) {
                if (ip != null && !ip.startsWith("127.") && !ip.contains(":")) return ip;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Override
    public void onDestroy() {
        stopAll();
        super.onDestroy();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "被控会话",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("远程控制被控端时的常驻通知");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent i = new Intent(this, HostActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setContentTitle("VANTA · 被控端")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setOngoing(true)
                .setContentIntent(pi)
                .setShowWhen(false);
        return b.build();
    }
}
