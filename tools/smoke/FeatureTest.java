import com.vanta.remote.net.FileSender;
import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Random;

/**
 * 特性冒烟测试：画质切换 / 剪贴板双向 / 文件推送。
 *
 * 编译：javac -d out -source 8 -target 8 src\com\feiyu\remote\net\*.java tools\smoke\FeatureTest.java
 * 运行：java -cp out FeatureTest 127.0.0.1 18898 <pin> <本地文件路径>
 */
public final class FeatureTest {

    private static boolean fail;

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 18898;
        String pin = args.length > 2 ? args[2] : "";
        String filePath = args.length > 3 ? args[3] : null;

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        Link link = new Link(s);
        link.setTimeout(8000);

        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf("feature-test").utf(pin);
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
            System.out.println("[FAIL] 握手失败: " + Proto.statusName(st) + " " + msg);
            System.exit(1);
        }
        System.out.println("[PASS] 握手成功: " + dev);
        link.setTimeout(5000);

        // ---- 1. 画质切换 ----
        Link.W q = new Link.W();
        q.i(2000000).i(2);
        link.send(Proto.T_QUALITY, q.toByteArray());
        String log = waitLog(link, "画质切换", 4000);
        if (log != null) System.out.println("[PASS] 画质切换生效: " + log);
        else System.out.println("[WARN] 没收到画质切换回执（无 root 时抓屏线程没起来，属预期）");

        // ---- 2. 剪贴板读取 ----
        link.send(Proto.T_CLIP_GET, new byte[0]);
        String clip = waitClip(link, 4000);
        if (clip != null) System.out.println("[PASS] 收到被控端剪贴板: [" + clip + "]");
        else System.out.println("[WARN] 没等到剪贴板回包（后台读剪贴板在 Android 10+ 可能被限制）");

        // ---- 3. 剪贴板写入 ----
        Link.W cs = new Link.W();
        cs.utf("飞鱼遥控测试文字 123");
        link.send(Proto.T_CLIP_SET, cs.toByteArray());
        String log2 = waitLog(link, "剪贴板", 4000);
        if (log2 != null) System.out.println("[PASS] 写入剪贴板回执: " + log2);

        // ---- 4. 文件推送 ----
        if (filePath != null) {
            File file = new File(filePath);
            if (!file.exists()) {
                System.out.println("[FAIL] 本地文件不存在: " + filePath);
                fail = true;
            } else {
                FileInputStream in = new FileInputStream(file);
                long size = file.length();
                long t0 = System.currentTimeMillis();
                boolean ok = FileSender.send(link, file.getName(), in, size, new FileSender.Listener() {
                    @Override
                    public void onProgress(String name, long sent, long total) {
                        System.out.println("       进度 " + (sent * 100 / Math.max(1, total)) + "% ("
                                + (sent / 1024) + " KB)");
                    }

                    @Override
                    public void onDone(String name, boolean ok2, String msg2) {
                        System.out.println("       " + (ok2 ? "发送完成" : "发送失败") + ": " + msg2);
                    }
                });
                in.close();
                long dt = Math.max(1, System.currentTimeMillis() - t0);
                double kbps = size * 8.0 / dt;
                if (ok) {
                    System.out.println("[PASS] 文件已推送: " + size + " B, 用时 " + dt + "ms ("
                            + String.format("%.0f", kbps) + " kbps)");
                } else {
                    System.out.println("[FAIL] 文件推送失败");
                    fail = true;
                }
                // 等被控端回执日志
                String saved = waitLog(link, "文件已保存", 5000);
                if (saved != null) System.out.println("[PASS] 被控端回执: " + saved);
                else System.out.println("[WARN] 没收到「文件已保存」回执");
            }
        }

        link.send(Proto.T_BYE, new byte[0]);
        link.close();
        s.close();
        System.out.println(fail ? "\n==== 存在失败项 ====" : "\n==== 特性测试通过 ====");
        System.exit(fail ? 1 : 0);
    }

    private static String waitLog(Link link, String keyword, int timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            link.setTimeout((int) Math.max(200, deadline - System.currentTimeMillis()));
            Link.Frame f;
            try {
                f = link.read();
            } catch (Exception e) {
                return null;
            }
            if (f.type == Proto.T_LOG) {
                String msg = new Link.R(f.data).utf();
                if (msg.contains(keyword)) return msg;
            } else if (f.type == Proto.T_STATS || f.type == Proto.T_VIDEO_DATA
                    || f.type == Proto.T_VIDEO_CONFIG) {
                // 忽略流数据
            } else if (f.type == Proto.T_BYE) {
                return null;
            }
        }
        return null;
    }

    private static String waitClip(Link link, int timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            link.setTimeout((int) Math.max(200, deadline - System.currentTimeMillis()));
            Link.Frame f;
            try {
                f = link.read();
            } catch (Exception e) {
                return null;
            }
            if (f.type == Proto.T_CLIP_DATA) return new Link.R(f.data).utf();
        }
        return null;
    }

    /** 生成一个随机内容的测试文件（用于验证完整性）。 */
    public static File makeTestFile(String path, int sizeKb) throws Exception {
        byte[] buf = new byte[sizeKb * 1024];
        new Random(42).nextBytes(buf);
        File f = new File(path);
        FileOutputStream out = new FileOutputStream(f);
        out.write(buf);
        out.close();
        return f;
    }
}
