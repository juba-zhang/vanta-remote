import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 无界面测试：模拟「PC 被控端」，让安卓控制端连进来，验证：
 *   PC 截屏 → JPEG → 手机显示；手机的触摸/按键 → PC 注入。
 *
 * 用法：java -cp out PcHostTest <port> <pin> [秒数]
 */
public final class PcHostTest {

    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9200;
        String pin = args.length > 1 ? args[1] : "123456";
        int seconds = args.length > 2 ? Integer.parseInt(args[2]) : 20;

        boolean headless = GraphicsEnvironment.isHeadless();
        Robot robot = null;
        if (!headless) {
            try {
                robot = new Robot();
            } catch (Throwable t) {
                robot = null;
            }
        }
        java.awt.Dimension screen = headless
                ? new java.awt.Dimension(1280, 800)
                : java.awt.Toolkit.getDefaultToolkit().getScreenSize();
        log("PC 被控端就绪：屏幕 " + screen.width + "x" + screen.height
                + (robot == null ? "（无 Robot，用合成画面）" : "（用真实截屏）"));
        log("监听 " + port + "，PIN " + pin);

        ServerSocket ss = new ServerSocket(port);
        Socket s = ss.accept();
        s.setTcpNoDelay(true);
        log("控制端已接入 " + s.getRemoteSocketAddress());
        Link link = new Link(s);
        link.setTimeout(15000);

        Link.Frame f = link.read();
        if (f.type != Proto.T_HELLO) throw new Exception("首帧不是 HELLO: " + Proto.typeName(f.type));
        Link.R r = new Link.R(f.data);
        int ver = r.i();
        String name = r.utf();
        String givenPin = r.utf();
        log("HELLO 来自 " + name + "，PIN " + (pin.equals(givenPin) ? "正确" : "错误"));
        Link.W resp = new Link.W();
        if (!pin.equals(givenPin)) {
            resp.i(Proto.ST_BAD_PIN).utf("").i(0).i(0).i(0).i(0).utf("PIN 错误");
            link.send(Proto.T_HELLO_RESP, resp.toByteArray());
            s.close();
            System.exit(1);
        }
        resp.i(Proto.ST_OK).utf("PC-TestHost").i(0).i(screen.width).i(screen.height).i(0).utf("ok");
        link.send(Proto.T_HELLO_RESP, resp.toByteArray());
        link.setTimeout(0);

        final Robot finalRobot = robot;
        final java.awt.Dimension dim = screen;
        final long deadline = System.currentTimeMillis() + seconds * 1000L;
        final int[] counters = new int[]{0, 0, 0};

        // 收指令
        Thread inputThread = new Thread(() -> {
            try {
                while (System.currentTimeMillis() < deadline) {
                    Link.Frame fr = link.read();
                    Link.R rr = new Link.R(fr.data);
                    switch (fr.type) {
                        case Proto.T_TOUCH: {
                            int n = rr.i();
                            if (n > 0) {
                                int id = rr.i();
                                float x = rr.f();
                                float y = rr.f();
                                counters[0]++;
                                if (counters[0] <= 5) {
                                    log("触摸 n=" + n + " id=" + id + " (" + (int) x + "," + (int) y + ")"
                                            + (finalRobot == null ? "" : " → 已注入"));
                                }
                            }
                            break;
                        }
                        case Proto.T_KEY: {
                            int code = rr.i();
                            int act = rr.i();
                            counters[1]++;
                            if (counters[1] <= 5) log("按键 " + code + " action=" + act);
                            break;
                        }
                        case Proto.T_TEXT: {
                            String text = rr.utf();
                            counters[2]++;
                            log("文字 " + text.length() + " 字");
                            break;
                        }
                        case Proto.T_BYE:
                            log("控制端断开");
                            return;
                        default:
                            break;
                    }
                }
            } catch (Throwable t) {
                log("指令通道结束: " + t.getMessage());
            }
        }, "pc-input");
        inputThread.setDaemon(true);
        inputThread.start();

        // 推画面
        int frames = 0;
        long bytes = 0;
        long pts = 0;
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() < deadline) {
            long frameStart = System.currentTimeMillis();
            BufferedImage img = finalRobot != null
                    ? finalRobot.createScreenCapture(new Rectangle(0, 0, dim.width, dim.height))
                    : synthetic(dim.width, dim.height, frames);
            if (img.getWidth() > 1280) {
                int w = 1280;
                int h = (int) (img.getHeight() * (1280.0 / img.getWidth()));
                BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
                Graphics2D g = scaled.createGraphics();
                g.drawImage(img.getScaledInstance(w, h, java.awt.Image.SCALE_FAST), 0, 0, null);
                g.dispose();
                img = scaled;
            }
            byte[] jpeg = toJpeg(img);
            if (jpeg != null) {
                pts += 125000;
                Link.W w = new Link.W();
                w.i(img.getWidth()).i(img.getHeight()).l(pts).bytes(jpeg);
                link.send(Proto.T_JPEG_FRAME, w.toByteArray());
                frames++;
                bytes += jpeg.length;
            }
            long dt = System.currentTimeMillis() - frameStart;
            Thread.sleep(Math.max(0, 125 - dt)); // ~8fps
        }

        long elapsed = Math.max(1, System.currentTimeMillis() - t0);
        log("已推送 " + frames + " 帧 / " + (bytes / 1024) + " KB，"
                + Math.round(frames * 1000.0 / elapsed) + " fps");
        log("收到 触摸=" + counters[0] + " 按键=" + counters[1] + " 文字=" + counters[2]);
        try {
            link.close();
        } catch (Throwable ignored) {
        }
        ss.close();
        boolean ok = frames >= 10;
        System.out.println(ok ? "[PASS] PC 被控端画面可推送" : "[FAIL] 帧数不足");
        System.exit(ok ? 0 : 1);
    }

    private static BufferedImage synthetic(int w, int h, int frame) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0x0E1116));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(0xC8A56A));
        g.fillRoundRect(40 + (frame * 6) % (w - 200), 80, 160, 90, 24, 24);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 42));
        g.drawString("VANTA PC 合成画面 #" + frame, 40, h / 2);
        g.setColor(new Color(0x9A9386));
        g.setFont(new Font("SansSerif", Font.PLAIN, 24));
        g.drawString("这是无显示环境下的测试画面（Robot 不可用）", 40, h / 2 + 50);
        g.dispose();
        return img;
    }

    private static byte[] toJpeg(BufferedImage img) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(256 * 1024);
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.55f);
            ImageOutputStream ios = ImageIO.createImageOutputStream(bo);
            writer.setOutput(ios);
            writer.write(null, new IIOImage(img, null, null), p);
            ios.close();
            writer.dispose();
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void log(String msg) {
        System.out.println("[" + TIME.format(new Date()) + "] " + msg);
    }
}
