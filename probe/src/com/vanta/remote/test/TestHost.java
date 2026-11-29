package com.vanta.remote.test;

import com.vanta.remote.host.Capturer;
import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.root.InputInject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * 测试探针：以 root 身份跑在 app_process 里，充当「被控端」，行为和 HostService 一致
 * （screenrecord 抓屏 + InputManager 注入），但不需要 App 通过 su 拉起自己。
 *
 * 仅用于本机验证，不参与 APK 运行逻辑。
 *
 * 用法：
 *   adb push vanta-probe.jar /data/local/tmp/
 *   adb shell "CLASSPATH=/data/local/tmp/vanta-probe.jar app_process /system/bin \
 *              com.vanta.remote.test.TestHost 8899 123456"
 */
public final class TestHost {

    private static long pts;
    private static InputInject inject;
    /** 测试用：不启动 screenrecord，改发假帧，用于区分「抓屏子进程」是否影响连接 */
    private static boolean noCap;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            System.out.println("[probe] FATAL: " + t);
            t.printStackTrace(System.out);
            System.out.flush();
        }
    }

    private static void run(String[] args) throws Exception {
        // 中继模式：--relay <中继host> <中继port> <设备码> <PIN> [tls]
        if (args.length >= 5 && "--relay".equals(args[0])) {
            runRelay(args);
            return;
        }
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8899;
        String pin = args.length > 1 ? args[1] : "";

        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(port), 4);
        System.out.println("[probe] listening " + port + " pin=" + (pin.isEmpty() ? "(none)" : pin));

        try {
            inject = new InputInject();
            System.out.println("[probe] injector ready uid=" + android.os.Process.myUid());
        } catch (Throwable t) {
            System.out.println("[probe] injector unavailable: " + t);
            t.printStackTrace(System.out);
        }
        System.out.flush();

        while (true) {
            Socket s = ss.accept();
            System.out.println("[probe] client " + s.getInetAddress().getHostAddress());
            try {
                serve(s, pin);
            } catch (Throwable t) {
                System.out.println("[probe] session error: " + t);
                t.printStackTrace(System.out);
            }
            try {
                s.close();
            } catch (Throwable ignored) {
            }
            System.out.println("[probe] session closed");
            System.out.flush();
        }
    }

    private static void runRelay(String[] args) throws Exception {
        String host = args[1];
        int port = Integer.parseInt(args[2]);
        String device = args[3];
        String pin = args[4];
        boolean tls = args.length > 5 && "tls".equalsIgnoreCase(args[5]);
        noCap = args.length > 6 && "nocap".equalsIgnoreCase(args[6]);
        System.out.println("[probe] relay mode -> " + host + ":" + port + " device=" + device
                + " tls=" + tls);
        int guard = 0;
        while (guard++ < 200) {
            Socket s = null;
            try {
                com.vanta.remote.net.RelayClient.Opened o =
                        com.vanta.remote.net.RelayClient.open(host, port, tls, null, 10000);
                s = o.socket;
                if (o.fingerprint != null) System.out.println("[probe] relay cert fp=" + o.fingerprint);
                com.vanta.remote.net.RelayClient.pair(s, "host", device, pin, "ProbeDevice", 10000);
                System.out.println("[probe] registered on relay, waiting controller");
                com.vanta.remote.net.RelayClient.awaitPair(s, 0);
                System.out.println("[probe] paired via relay");
                serve(s, pin);
            } catch (Throwable t) {
                System.out.println("[probe] relay error: " + t);
            } finally {
                if (s != null) {
                    try {
                        s.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private static void serve(Socket s, String pin) throws Exception {
        Link link = new Link(s);
        link.setTimeout(10000);
        Link.Frame f = link.read();
        Link.R r = new Link.R(f.data);
        int ver = r.i();
        String name = r.utf();
        String given = r.utf();
        System.out.println("[probe] hello ver=" + ver + " name=" + name + " pin=" + given);
        if (ver != Proto.VERSION || (!pin.isEmpty() && !pin.equals(given))) {
            Link.W w = new Link.W();
            w.i(Proto.ST_BAD_PIN).utf("").i(35).i(0).i(0).i(0).utf("bad pin");
            link.send(Proto.T_HELLO_RESP, w.toByteArray());
            return;
        }
        Link.W w = new Link.W();
        w.i(Proto.ST_OK).utf("ProbeDevice").i(35).i(0).i(0).i(0).utf("ok");
        link.send(Proto.T_HELLO_RESP, w.toByteArray());
        link.setTimeout(0);

        final Link flink = link;
        if (noCap) {
            System.out.println("[probe] nocap 模式：只发假帧");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Link.W cfg = new Link.W();
                        cfg.i(Proto.CODEC_AVC).i(1600).i(900).i(0)
                                .bytes(new byte[]{0x67, 0x42, 0, 0x29})
                                .bytes(new byte[]{0x68, (byte) 0xCE, 0x3C, (byte) 0x80});
                        flink.send(Proto.T_VIDEO_CONFIG, cfg.toByteArray());
                        byte[] fake = new byte[4096];
                        for (int i = 0; i < 400; i++) {
                            Link.W w = new Link.W();
                            w.l(i * 16666L).i(i % 30 == 0 ? 1 : 0).bytes(fake);
                            flink.send(Proto.T_VIDEO_DATA, w.toByteArray());
                            Thread.sleep(50);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "fake-video").start();
        }
        Capturer cap = new Capturer(new Capturer.Exec() {
            @Override
            public Process run(String cmd) throws IOException {
                return Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", cmd});
            }
        }, 8000000, new Capturer.Sink() {
            @Override
            public void onConfig(byte[] sps, byte[] pps, int width, int height) {
                System.out.println("[probe] video config " + width + "x" + height
                        + " sps=" + sps.length + "B pps=" + pps.length + "B");
                try {
                    Link.W p = new Link.W();
                    p.i(Proto.CODEC_AVC).i(width).i(height).i(0).bytes(sps).bytes(pps);
                    flink.send(Proto.T_VIDEO_CONFIG, p.toByteArray());
                } catch (IOException e) {
                    System.out.println("[probe] send config failed " + e);
                }
            }

            @Override
            public void onAccessUnit(byte[] avcc, boolean keyframe) {
                try {
                    Link.W p = new Link.W();
                    p.l(pts).i(keyframe ? 1 : 0).bytes(avcc);
                    pts += 16666;
                    flink.send(Proto.T_VIDEO_DATA, p.toByteArray());
                } catch (IOException e) {
                    System.out.println("[probe] send video failed " + e);
                }
            }

            @Override
            public void onLog(String msg) {
                System.out.println("[probe] " + msg);
            }
        });
        if (!noCap) cap.start();

        try {
            while (true) {
                Link.Frame fr = link.read();
                if (fr.type == Proto.T_QUALITY || fr.type == Proto.T_FILE_BEGIN
                        || fr.type == Proto.T_FILE_CHUNK || fr.type == Proto.T_FILE_END) {
                    System.out.println("[probe] frame " + Proto.typeName(fr.type) + " len=" + fr.data.length);
                }
                switch (fr.type) {
                    case Proto.T_TOUCH: {
                        Link.R rr = new Link.R(fr.data);
                        int n = rr.i();
                        int[] ids = new int[n];
                        float[] xs = new float[n];
                        float[] ys = new float[n];
                        for (int i = 0; i < n; i++) {
                            ids[i] = rr.i();
                            xs[i] = rr.f();
                            ys[i] = rr.f();
                        }
                        System.out.println("[probe] touch n=" + n
                                + (n > 0 ? " first=(" + xs[0] + "," + ys[0] + ")" : ""));
                        if (inject != null) inject.touch(ids, xs, ys);
                        break;
                    }
                    case Proto.T_KEY: {
                        Link.R rr = new Link.R(fr.data);
                        int code = rr.i();
                        int act = rr.i();
                        System.out.println("[probe] key " + code + " action=" + act);
                        if (inject != null) inject.key(code, act);
                        break;
                    }
                    case Proto.T_TEXT: {
                        String text = new Link.R(fr.data).utf();
                        System.out.println("[probe] text " + text);
                        if (inject != null) inject.text(text);
                        break;
                    }
                    case Proto.T_REQ_KEY:
                        System.out.println("[probe] keyframe requested");
                        cap.requestKeyframe();
                        break;
                    case Proto.T_CLIP_GET: {
                        Link.W pw = new Link.W();
                        pw.utf("probe-clipboard");
                        link.send(Proto.T_CLIP_DATA, pw.toByteArray());
                        System.out.println("[probe] clipboard sent");
                        break;
                    }
                    case Proto.T_PING:
                        link.send(Proto.T_PONG, new byte[0]);
                        break;
                    case Proto.T_BYE:
                        System.out.println("[probe] bye");
                        return;
                    default:
                        break;
                }
            }
        } finally {
            if (!noCap) cap.stop();
            if (inject != null) inject.releaseAll();
            link.close();
            System.out.flush();
        }
    }
}
