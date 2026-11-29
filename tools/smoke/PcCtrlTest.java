import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 无界面测试：模拟「PC 控制端」连到安卓被控端，验证 JPEG 帧模式。
 *
 * 用法：java -cp out PcCtrlTest <host> <port> <pin>
 * 会请求 JPEG 画面、统计帧数与大小、保存第一帧为 out/pc-frame.jpg，并下发一次触摸。
 */
public final class PcCtrlTest {

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8899;
        String pin = args.length > 2 ? args[2] : "1234";

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        Link l = new Link(s);
        l.setTimeout(8000);
        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf("PcCtrlTest").utf(pin);
        l.send(Proto.T_HELLO, hello.toByteArray());
        Link.Frame f = l.read();
        if (f.type != Proto.T_HELLO_RESP) throw new Exception("握手异常: " + Proto.typeName(f.type));
        Link.R r = new Link.R(f.data);
        int st = r.i();
        String dev = r.utf();
        r.i();
        int w = r.i();
        int h = r.i();
        r.i();
        String msg = r.utf();
        if (st != Proto.ST_OK) throw new Exception("握手状态 " + Proto.statusName(st) + " " + msg);
        System.out.println("[握手] " + dev + "  " + w + "x" + h);
        l.setTimeout(0);

        // 请求 JPEG 模式（PC 端没有硬件解码器）
        l.send(Proto.T_VIDEO_FMT, new Link.W().i(2).toByteArray());

        int frames = 0;
        long bytes = 0;
        int firstW = 0;
        int firstH = 0;
        long t0 = System.currentTimeMillis();
        while (frames < 30 && System.currentTimeMillis() - t0 < 15000) {
            Link.Frame fr = l.read();
            Link.R rr = new Link.R(fr.data);
            if (fr.type == Proto.T_JPEG_FRAME) {
                int jw = rr.i();
                int jh = rr.i();
                rr.l();
                byte[] jpeg = rr.bytes();
                frames++;
                bytes += jpeg.length;
                if (frames == 1) {
                    firstW = jw;
                    firstH = jh;
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream("out/pc-frame.jpg")) {
                        out.write(jpeg);
                    }
                    System.out.println("[首帧] " + jw + "x" + jh + "  " + (jpeg.length / 1024) + " KB  已存 out/pc-frame.jpg");
                }
                if (frames % 10 == 0) {
                    System.out.println("[帧] 已收 " + frames + " 张，累计 " + (bytes / 1024) + " KB");
                }
            } else if (fr.type == Proto.T_LOG) {
                System.out.println("[host] " + rr.utf());
            } else if (fr.type == Proto.T_VIDEO_CONFIG) {
                System.out.println("[!] 对端仍在发编码流配置，JPEG 未生效");
            } else if (fr.type == Proto.T_STATS) {
                System.out.println("[stats] " + rr.i() + " fps / " + rr.i() + " kbps");
            }
        }
        long dt = Math.max(1, System.currentTimeMillis() - t0);
        System.out.println("[统计] " + frames + " 帧 / " + (bytes / 1024) + " KB / " + dt + "ms ≈ "
                + Math.round(frames * 1000.0 / dt) + " fps");

        // 下发一次触摸（点屏幕中心）
        Link.W t = new Link.W();
        t.i(1).i(0).f(firstW / 2f).f(firstH / 2f);
        l.send(Proto.T_TOUCH, t.toByteArray());
        Thread.sleep(150);
        l.send(Proto.T_TOUCH, new Link.W().i(0).toByteArray());
        System.out.println("[输入] 已发送一次点击 (" + (firstW / 2) + "," + (firstH / 2) + ")");

        l.send(Proto.T_BYE, new byte[0]);
        l.close();
        System.out.println(frames >= 10 ? "[PASS] 安卓被控端 JPEG 模式可用" : "[FAIL] 帧数不足");
        System.exit(frames >= 10 ? 0 : 1);
    }
}
