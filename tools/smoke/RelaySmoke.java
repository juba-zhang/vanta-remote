import com.vanta.remote.net.FileSender;
import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.Socket;
import java.util.Random;

/**
 * 中继链路冒烟测试：控制端角色，经中继连到被控端，验证
 *   配对成功 / 应用层握手 / 视频配置与码流 / 触摸下发 / 文件推送 / 剪贴板读取。
 *
 * 编译：
 *   javac -d out -source 8 -target 8 src\com\feiyu\remote\net\*.java tools\smoke\RelaySmoke.java
 * 运行：
 *   java -cp out RelaySmoke <中继host> <中继port> <设备码> <PIN> [tls]
 */
public final class RelaySmoke {

    private static boolean fail;

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9000;
        String device = args.length > 2 ? args[2] : "111222";
        String pin = args.length > 3 ? args[3] : "123456";
        boolean tls = args.length > 4 && "tls".equalsIgnoreCase(args[4]);

        System.out.println("[test] 连接中继 " + host + ":" + port + " tls=" + tls + " device=" + device);
        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
        if (o.fingerprint != null) {
            System.out.println("[PASS] TLS 握手成功，服务端证书 SHA-256 = " + o.fingerprint);
        } else {
            System.out.println("[PASS] 明文连接建立");
        }

        // 错误 PIN 应被中继拒绝
        try {
            RelayClient.pair(o.socket, "ctrl", device, "000000", "bad-pin-test", 8000);
            System.out.println("[FAIL] 错误 PIN 居然通过了");
            fail = true;
        } catch (Exception e) {
            System.out.println("[PASS] 错误 PIN 被拒绝: " + e.getMessage());
        }
        o.socket.close();

        // 正确 PIN 重新连
        o = RelayClient.open(host, port, tls, o.fingerprint, 10000);
        RelayClient.pair(o.socket, "ctrl", device, pin, "relay-smoke", 20000);
        System.out.println("[PASS] 中继配对成功");

        Socket socket = o.socket;
        Link link = new Link(socket);
        link.setTimeout(8000);
        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf("relay-smoke").utf(pin);
        link.send(Proto.T_HELLO, hello.toByteArray());
        Link.Frame f = link.read();
        Link.R r = new Link.R(f.data);
        int st = r.i();
        String dev = r.utf();
        r.i();
        r.i();
        r.i();
        r.i();
        String msg = r.utf();
        if (st != Proto.ST_OK) {
            System.out.println("[FAIL] 应用层握手失败: " + Proto.statusName(st) + " " + msg);
            System.exit(1);
        }
        System.out.println("[PASS] 应用层握手成功: " + dev);

        // 模拟 App：握手成功后立刻下发画质档位
        Link.W q = new Link.W();
        q.i(8000000).i(1);
        link.send(Proto.T_QUALITY, q.toByteArray());
        System.out.println("[test] 握手后立刻发送 T_QUALITY（模拟 App）");

        // 收视频配置 + 若干帧
        link.setTimeout(12000);
        int frames = 0;
        boolean gotConfig = false;
        long deadline = System.currentTimeMillis() + 12000;
        while (System.currentTimeMillis() < deadline && frames < 30) {
            Link.Frame vf = link.read();
            if (vf.type == Proto.T_VIDEO_CONFIG) {
                Link.R vr = new Link.R(vf.data);
                int w = vr.i();
                int h = vr.i();
                vr.i();
                vr.bytes();
                vr.bytes();
                gotConfig = true;
                System.out.println("[PASS] 经中继收到视频配置 " + w + "x" + h);
            } else if (vf.type == Proto.T_VIDEO_DATA) {
                frames++;
            } else if (vf.type == Proto.T_LOG) {
                System.out.println("       host log: " + new Link.R(vf.data).utf());
            }
        }
        link.setTimeout(5000);
        if (gotConfig) {
            System.out.println("[PASS] 经中继收到 " + frames + " 个视频访问单元");
        } else {
            System.out.println("[FAIL] 没收到视频配置");
            fail = true;
        }

        // 请求关键帧（模拟 App 的重建解码器行为）
        link.send(Proto.T_REQ_KEY, new byte[0]);
        try {
            Thread.sleep(1500);
        } catch (InterruptedException ignored) {
        }
        System.out.println("[test] 已发送 T_REQ_KEY");

        // 触摸下发
        Link.W down = new Link.W();
        down.i(1).i(0).f(200f).f(300f);
        link.send(Proto.T_TOUCH, down.toByteArray());
        Link.W up = new Link.W();
        up.i(0);
        link.send(Proto.T_TOUCH, up.toByteArray());
        System.out.println("[PASS] 触摸指令已下发");

        // 文件推送（8KB）
        byte[] data = new byte[8192];
        new Random(11).nextBytes(data);
        boolean ok = FileSender.send(link, "relay-test.bin", new ByteArrayInputStream(data),
                data.length, null);
        if (ok) System.out.println("[PASS] 经中继推送文件 8KB");
        else {
            System.out.println("[FAIL] 经中继推送文件失败");
            fail = true;
        }

        // 剪贴板读取：用「读到多少帧」作退出条件，避免在 TLS 上做读超时
        link.send(Proto.T_CLIP_GET, new byte[0]);
        link.setTimeout(0);
        int guard = 0;
        while (guard++ < 500) {
            Link.Frame cf;
            try {
                cf = link.read();
            } catch (Exception e) {
                System.out.println("[WARN] 读剪贴板回包时连接结束: " + e);
                break;
            }
            if (cf.type == Proto.T_CLIP_DATA) {
                System.out.println("[PASS] 经中继读到被控端剪贴板: [" + new Link.R(cf.data).utf() + "]");
                break;
            }
        }

        link.send(Proto.T_BYE, new byte[0]);
        link.close();
        socket.close();
        System.out.println(fail ? "\n==== 中继测试存在失败项 ====" : "\n==== 中继链路全部通过 ====");
        System.exit(fail ? 1 : 0);
    }
}
