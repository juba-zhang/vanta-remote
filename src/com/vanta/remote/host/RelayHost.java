package com.vanta.remote.host;

import android.content.Context;
import android.os.Build;

import com.vanta.remote.net.RelayClient;

import java.net.Socket;

/**
 * 被控端的中继模式：主动连到公网中继登记设备码，等控制端接入，
 * 然后把这根 socket 当作「一条普通连接」交给 {@link Session} —— 业务协议与局域网模式完全一致。
 *
 * 断线自动重连（指数退避），方便无人值守。
 */
public final class RelayHost {

    public interface Log {
        void log(String s);
    }

    private static final String PREF_FP = "relay_fp";

    private final Context ctx;
    private final String pin;
    private final String relayHost;
    private final int relayPort;
    private final boolean tls;
    private volatile String device;
    private final Log log;

    /** 中继侧已经校验过 PIN，这里给会话层一个常量 gate */
    private final PinGate sessionGate = new PinGate() {
        @Override
        public String currentPin() {
            return pin;
        }

        @Override
        public boolean expired() {
            return false;
        }
    };

    private volatile boolean running;
    private volatile Socket socket;
    private Thread thread;

    public RelayHost(Context ctx, String pin, String relayHost, int relayPort,
                     boolean tls, String device, Log log) {
        this.ctx = ctx.getApplicationContext();
        this.pin = pin;
        this.relayHost = relayHost;
        this.relayPort = relayPort;
        this.tls = tls;
        this.device = device;
        this.log = log;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "fy-relay-host");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void loop() {
        long backoff = 2000;
        while (running) {
            Socket s = null;
            Session session = null;
            boolean paired = false;
            try {
                String pinned = ctx.getSharedPreferences("fy", Context.MODE_PRIVATE)
                        .getString(PREF_FP, null);
                String code = currentDevice();
                log.log("连接中继 " + relayHost + ":" + relayPort + (tls ? "（TLS）" : "（明文）"));
                RelayClient.Opened o = RelayClient.open(relayHost, relayPort, tls, pinned, 10000);
                s = o.socket;
                socket = s;
                if (o.fingerprint != null && pinned == null) {
                    ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                            .putString(PREF_FP, o.fingerprint).apply();
                    log.log("首次连接，已记住中继证书指纹: " + o.fingerprint);
                }
                RelayClient.pair(s, "host", code, pin, Build.MODEL, 10000);
                HostCore.running = true;
                HostCore.port = relayPort;
                HostCore.notifyChanged();
                log.log("已在中继登记，设备码 " + code + "，等待控制端接入 …");

                RelayClient.awaitPair(s, 0);
                paired = true;
                log.log("控制端已通过中继接入");
                HostCore.clientConnected = true;
                HostCore.clientInfo = "控制端 @ 中继";
                HostCore.notifyChanged();

                session = new Session(ctx, s, sessionGate, "relay");
                if (!session.handshake()) {
                    log.log("中继透传的应用层握手失败");
                    session.close(null);
                    session = null;
                } else {
                    session.start();
                    while (running && session.isAlive()) {
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException e) {
                            break;
                        }
                    }
                    session.close("中继会话结束");
                    session = null;
                }
                backoff = 2000;
            } catch (RelayClient.PinMismatchException e) {
                log.log("中继证书指纹变了，已断开以防中间人：\n" + e.getMessage()
                        + "\n若你确认换过中继证书，请到设置里清除指纹");
                backoff = 30000;
            } catch (Throwable t) {
                if (running) {
                    String msg = String.valueOf(t.getMessage());
                    if (msg.contains("一次性设备码")) {
                        // 一次性设备码：这个码已被用掉，立刻换新码重新登记
                        log.log("设备码已被使用过，自动更换新码后重新登记");
                        HostCore.rotateDeviceCode(ctx);
                        backoff = 1000;
                    } else {
                        log.log("中继异常: " + msg);
                    }
                }
            } finally {
                if (session != null) session.close(null);
                socket = null;
                if (s != null) {
                    try {
                        s.close();
                    } catch (Throwable ignored) {
                    }
                }
                HostCore.clientConnected = false;
                HostCore.clientInfo = "";
                HostCore.notifyChanged();
                if (paired && HostCore.oneTimeCode) {
                    // 一次性设备码：一次会话用完即换，控制端下次要用新码
                    HostCore.rotateDeviceCode(ctx);
                    backoff = 1000;
                }
            }
            if (!running) break;
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                break;
            }
            backoff = Math.min(30000, backoff * 2);
        }
        HostCore.running = false;
        HostCore.notifyChanged();
        log.log("中继模式已停止");
    }

    /** 当前应登记的设备码：一次性模式以 HostCore 里的实时值为准（会被自动轮换）。 */
    private String currentDevice() {
        String live = HostCore.deviceCode;
        if (live != null && live.length() > 0) return live;
        return device;
    }

    /** 清掉记住的中继证书指纹。 */    public static void clearFingerprint(Context ctx) {
        ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).edit().remove(PREF_FP).apply();
    }

    public static String fingerprint(Context ctx) {
        return ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).getString(PREF_FP, null);
    }
}
