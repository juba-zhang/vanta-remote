import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * 桌面冒烟测试客户端：复用真实协议代码，验证
 *   1) PIN 错误被拒
 *   2) 握手成功
 *   3) 视频配置（SPS/PPS/尺寸）与 AVCC 访问单元结构正确
 *   4) 触摸/按键下发后，被控端界面确实发生变化（由外部脚本用 dumpsys 校验）
 *
 * 编译：javac -d out src\com\feiyu\remote\net\*.java tools\smoke\Smoke.java
 * 运行：java -cp out Smoke 127.0.0.1 18899 123456
 */
public final class Smoke {

    private static boolean fail;

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 18899;
        String pin = args.length > 2 ? args[2] : "";
        String mode = args.length > 3 ? args[3] : "full";

        if (!"stream".equals(mode)) {
            checkBadPin(host, port);
        }
        checkGoodPinAndStream(host, port, pin);

        System.out.println(fail ? "\n==== 测试存在失败项 ====" : "\n==== 全部通过 ====");
        System.exit(fail ? 1 : 0);
    }

    private static void ok(String msg) {
        System.out.println("[PASS] " + msg);
    }

    private static void bad(String msg) {
        fail = true;
        System.out.println("[FAIL] " + msg);
    }

    private static Socket connect(String host, int port) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        return s;
    }

    private static int handshake(Link link, String name, String pin) throws IOException {
        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf(name).utf(pin);
        link.send(Proto.T_HELLO, hello.toByteArray());
        Link.Frame f = link.read();
        if (f.type != Proto.T_HELLO_RESP) throw new IOException("unexpected " + Proto.typeName(f.type));
        Link.R r = new Link.R(f.data);
        int status = r.i();
        String dev = r.utf();
        int api = r.i();
        int w = r.i();
        int h = r.i();
        int rot = r.i();
        String msg = r.utf();
        System.out.println("       握手: status=" + Proto.statusName(status) + " dev=" + dev
                + " api=" + api + " screen=" + w + "x" + h + " rot=" + rot + " msg=" + msg);
        return status;
    }

    private static void checkBadPin(String host, int port) {
        try {
            Socket s = connect(host, port);
            Link link = new Link(s);
            link.setTimeout(8000);
            int st = handshake(link, "smoke-badpin", "000000");
            if (st == Proto.ST_BAD_PIN) ok("错误 PIN 被正确拒绝");
            else bad("错误 PIN 未被拒绝，status=" + st);
            link.close();
            s.close();
        } catch (Throwable t) {
            bad("错误 PIN 用例异常: " + t);
        }
    }

    private static void checkGoodPinAndStream(String host, int port, String pin) {
        Socket s = null;
        Link link = null;
        try {
            s = connect(host, port);
            link = new Link(s);
            link.setTimeout(8000);
            int st = handshake(link, "smoke-good", pin);
            if (st != Proto.ST_OK) {
                bad("正确 PIN 握手失败 status=" + st);
                return;
            }
            ok("正确 PIN 握手成功");
            link.setTimeout(15000);

            int cfgW = 0, cfgH = 0;
            byte[] sps = null, pps = null;
            List<Integer> auNalCounts = new ArrayList<Integer>();
            int frames = 0, keyframes = 0;
            long totalBytes = 0;
            boolean sawIdr = false;
            boolean badFrame = false;
            long deadline = System.currentTimeMillis() + 12000;

            while (System.currentTimeMillis() < deadline && frames < 60) {
                Link.Frame f = link.read();
                if (f.type == Proto.T_VIDEO_CONFIG) {
                    Link.R r = new Link.R(f.data);
                    cfgW = r.i();
                    cfgH = r.i();
                    r.i();
                    sps = r.bytes();
                    pps = r.bytes();
                    System.out.println("       配置: " + cfgW + "x" + cfgH
                            + " sps=" + sps.length + "B(nri=" + ((sps[0] >> 5) & 3) + ",type=" + (sps[0] & 0x1f) + ")"
                            + " pps=" + pps.length + "B(type=" + (pps[0] & 0x1f) + ")");
                } else if (f.type == Proto.T_VIDEO_DATA) {
                    Link.R r = new Link.R(f.data);
                    r.l();
                    int flags = r.i();
                    byte[] au = r.bytes();
                    frames++;
                    totalBytes += au.length;
                    if ((flags & 1) != 0) keyframes++;
                    // 访问单元应为 Annex-B：以 00 00 01 / 00 00 00 01 分隔的 NAL
                    int nals = 0;
                    int off = 0;
                    while (true) {
                        int sc = -1;
                        for (int i = off; i + 2 < au.length; i++) {
                            if (au[i] == 0 && au[i + 1] == 0 && au[i + 2] == 1) {
                                sc = i;
                                break;
                            }
                        }
                        if (sc < 0) break;
                        int nalStart = sc + 3;
                        if (nalStart >= au.length) {
                            badFrame = true;
                            break;
                        }
                        int type = au[nalStart] & 0x1f;
                        if (type == 5) sawIdr = true;
                        if (type < 1 || type > 12) badFrame = true;
                        nals++;
                        off = nalStart;
                    }
                    if (nals == 0) badFrame = true;
                    auNalCounts.add(nals);
                } else if (f.type == Proto.T_LOG) {
                    System.out.println("       host log: " + new Link.R(f.data).utf());
                } else if (f.type == Proto.T_STATS) {
                    break;
                }
            }

            if (cfgW > 0 && cfgH > 0) ok("收到视频配置 " + cfgW + "x" + cfgH);
            else bad("没有收到有效的视频配置");

            if (sps != null && (sps[0] & 0x1f) == 7) ok("SPS 合法 (NAL type 7)");
            else bad("SPS 非法");

            if (pps != null && (pps[0] & 0x1f) == 8) ok("PPS 合法 (NAL type 8)");
            else bad("PPS 非法");

            if (frames > 5) ok("收到 " + frames + " 个访问单元, 平均 " + (totalBytes / frames) + " B/AU");
            else bad("访问单元过少: " + frames);

            if (!badFrame) ok("所有访问单元 Annex-B 结构正确");
            else bad("存在结构损坏的访问单元");

            if (sawIdr) ok("码流包含 IDR 关键帧 (NAL type 5)");
            else bad("码流缺少 IDR 关键帧");

            if (keyframes > 0) ok("关键帧标记正确 (" + keyframes + " 个)");
            else bad("没有关键帧标记");

            // ---- 输入下发 ----
            System.out.println("       下发一次点击 + 一次 HOME");
            sendTap(link, cfgW / 2f, cfgH / 2f);
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }
            sendKey(link, 3);
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }

            // 清空手势，避免被控端卡在按下状态
            Link.W empty = new Link.W();
            empty.i(0);
            link.send(Proto.T_TOUCH, empty.toByteArray());

            link.send(Proto.T_BYE, new byte[0]);
            ok("输入指令已下发并正常结束会话");
        } catch (Throwable t) {
            bad("正常连接用例异常: " + t);
            t.printStackTrace();
        } finally {
            try {
                if (link != null) link.close();
            } catch (Throwable ignored) {
            }
            try {
                if (s != null) s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void sendTap(Link link, float x, float y) throws IOException {
        Link.W w = new Link.W();
        w.i(1).i(0).f(x).f(y);
        link.send(Proto.T_TOUCH, w.toByteArray());
        Link.W up = new Link.W();
        up.i(0);
        link.send(Proto.T_TOUCH, up.toByteArray());
    }

    private static void sendKey(Link link, int code) throws IOException {
        Link.W w = new Link.W();
        w.i(code).i(0);
        link.send(Proto.T_KEY, w.toByteArray());
        Link.W w2 = new Link.W();
        w2.i(code).i(1);
        link.send(Proto.T_KEY, w2.toByteArray());
    }
}
