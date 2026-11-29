import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;

import java.net.Socket;
import java.util.Random;

/**
 * 纯桌面对端到端：一个假被控端持续推视频帧，一个控制端收帧，两端都经中继。
 * 用来在不牵扯手机/Apk 的情况下验证中继转发是否稳定。
 *
 * 用法：java -cp out RelayPairTest <中继host> <port> <设备码> <PIN> [tls]
 */
public final class RelayPairTest {

    private static final int FRAMES = 200;
    private static final int FRAME_BYTES = 20 * 1024;

    public static void main(String[] args) throws Exception {
        final String host = args.length > 0 ? args[0] : "127.0.0.1";
        final int port = args.length > 1 ? Integer.parseInt(args[1]) : 9000;
        final String device = args.length > 2 ? args[2] : "333444";
        final String pin = args.length > 3 ? args[3] : "123456";
        final boolean tls = args.length > 4 && "tls".equalsIgnoreCase(args[4]);

        Thread hostThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    runHost(host, port, device, pin, tls);
                } catch (Throwable t) {
                    System.out.println("[host] 失败: " + t);
                }
            }
        }, "fake-host");
        hostThread.start();
        Thread.sleep(800);

        System.out.println("[ctrl] 连接中继…");
        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
        RelayClient.pair(o.socket, "ctrl", device, pin, "pair-test", 15000);
        System.out.println("[ctrl] 配对成功，开始收帧");
        Socket s = o.socket;
        Link link = new Link(s);
        long t0 = System.currentTimeMillis();
        int frames = 0;
        int bytes = 0;
        boolean config = false;
        while (frames < FRAMES) {
            Link.Frame f = link.read();
            if (f.type == Proto.T_VIDEO_CONFIG) {
                config = true;
            } else if (f.type == Proto.T_VIDEO_DATA) {
                Link.R r = new Link.R(f.data);
                r.l();
                r.i();
                byte[] au = r.bytes();
                frames++;
                bytes += au.length;
            } else if (f.type == Proto.T_LOG) {
                System.out.println("[ctrl] host log: " + new Link.R(f.data).utf());
            }
        }
        long dt = Math.max(1, System.currentTimeMillis() - t0);
        System.out.println("[ctrl] 收到 " + frames + " 帧 / " + bytes + " 字节，用时 " + dt + "ms ("
                + (bytes * 8L / dt) + " kbps)，config=" + config);
        System.out.println(frames >= FRAMES ? "[PASS] 中继转发稳定" : "[FAIL] 帧数不足");
        s.close();
        System.exit(frames >= FRAMES ? 0 : 1);
    }

    private static void runHost(String relayHost, int relayPort, String device, String pin, boolean tls)
            throws Exception {
        RelayClient.Opened o = RelayClient.open(relayHost, relayPort, tls, null, 10000);
        Socket s = o.socket;
        RelayClient.pair(s, "host", device, pin, "fake-host", 10000);
        System.out.println("[host] 已登记，等待控制端");
        RelayClient.awaitPair(s, 0);
        System.out.println("[host] 已配对，开始推流");

        final Socket fs = s;
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Link l = new Link(fs);
                    while (true) {
                        Link.Frame f = l.read();
                        if (f.type == Proto.T_BYE) return;
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "fake-host-read");
        reader.setDaemon(true);
        reader.start();

        // 注意：Link 的输出流与读线程共享同一个 socket，这里用一个独立的 Link 实例写
        Link out = new Link(s);
        Link.W cfg = new Link.W();
        byte[] sps = new byte[]{0x67, 0x42, 0, 0x29};
        byte[] pps = new byte[]{0x68, (byte) 0xCE, 0x3C, (byte) 0x80};
        cfg.i(1600).i(900).i(0).bytes(sps).bytes(pps);
        out.send(Proto.T_VIDEO_CONFIG, cfg.toByteArray());

        Random rnd = new Random(1);
        byte[] au = new byte[FRAME_BYTES];
        for (int i = 0; i < FRAMES; i++) {
            rnd.nextBytes(au);
            Link.W w = new Link.W();
            w.l(i * 16666L).i(i % 30 == 0 ? 1 : 0).bytes(au);
            out.send(Proto.T_VIDEO_DATA, w.toByteArray());
            Thread.sleep(10);
        }
        System.out.println("[host] 推流完成");
        out.send(Proto.T_BYE, new byte[0]);
    }
}
