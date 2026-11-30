package com.vanta.pc;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * VANTA 桌面客户端（纯 Java，无第三方依赖）。
 *
 * 界面按《VANTA 桌面版 UI》设计稿实现：
 *   左侧导航（连接 / 最近连接 / 文件 / 设置）+ 右侧内容区；
 *   会话页三栏：工具列 · 画面 · 参数面板（画质 / 编码 / 声音 / 日志）。
 *
 * 画面：PC 没有可靠的 H.264 解码器，与手机端约定 JPEG 帧模式（T_VIDEO_FMT / T_JPEG_FRAME）。
 */
public final class VantaPc extends JFrame {

    static final String VERSION = "2.0";

    private final Shell shell = new Shell();

    public VantaPc() {
        super("VANTA " + VERSION);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1280, 820);
        setMinimumSize(new Dimension(1080, 680));
        setLocationRelativeTo(null);
        setContentPane(shell);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shell.shutdown();
            }
        });
    }

    /** 命令行直连：java -jar vanta-pc.jar <host> <port> <pin> [relayDeviceCode] */
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            VantaPc app = new VantaPc();
            app.setVisible(true);
            String check = System.getenv("VANTA_UI_CHECK");
            if (check != null && !check.isEmpty()) {
                app.uiSelfCheck(Integer.parseInt(check.trim()));
            }
            if (args.length >= 3) {
                app.shell.connectView.autoConnect(args[0], args[1], args[2],
                        args.length >= 4 ? args[3] : null);
            }
        });
    }

    /** 自检：把被布局拉变形的控件尺寸打到标准输出，然后退出。 */
    private void uiSelfCheck(int page) {
        shell.show(page);
        javax.swing.Timer t = new javax.swing.Timer(1600, e -> {
            java.util.List<String> bad = new java.util.ArrayList<>();
            collectStretched(shell, bad);
            System.out.println("UI-CHECK page=" + page + " 拉伸控件=" + bad.size());
            for (String s : bad) System.out.println("  " + s);
            System.out.println("UI-CHECK done");
            System.exit(0);
        });
        t.setRepeats(false);
        t.start();
    }

    private static void collectStretched(java.awt.Container c, java.util.List<String> out) {
        for (java.awt.Component k : c.getComponents()) {
            boolean ours = k instanceof PillButton || k instanceof Segmented || k instanceof RoundField
                    || k instanceof Check || k instanceof FlowRow || k instanceof ListRow;
            Dimension p = k.getPreferredSize();
            if (ours && p.height > 0 && k.getHeight() > p.height + 8) {
                StringBuilder chain = new StringBuilder();
                for (java.awt.Container q = k.getParent(); q != null && chain.length() < 120;
                        q = q.getParent()) {
                    chain.append('/').append(q.getClass().getSimpleName());
                }
                out.add(k.getClass().getSimpleName() + " " + k.getWidth() + "x" + k.getHeight()
                        + " 期望 " + p.width + "x" + p.height + "  父级" + chain);
            }
            if (k instanceof java.awt.Container) collectStretched((java.awt.Container) k, out);
        }
    }

    /* ============================================================ */
    /*                     设计系统（对齐手机端）                     */
    /* ============================================================ */

    static final class Theme {
        static final Color BG = new Color(0x0E1116);
        static final Color SURFACE = new Color(0x171C24);
        static final Color SURFACE_2 = new Color(0x222833);
        static final Color STROKE = new Color(0x2C3340);
        static final Color TEXT = new Color(0xF3EFE6);
        static final Color TEXT_DIM = new Color(0x9A9386);
        static final Color TEXT_FAINT = new Color(0x6A635A);
        static final Color ACCENT = new Color(0xC8A56A);
        static final Color ACCENT_2 = new Color(0xE0C48C);
        static final Color ACCENT_FG = new Color(0x1A140C);
        static final Color DANGER = new Color(0xD46A6A);
        static final Color DANGER_BG = new Color(0x3A2024);
        static final Color OK = new Color(0x8FC79F);
        static final Color WARN = new Color(0xD9A05F);

        static final int CARD_RADIUS = 18;
        static final int ROW_RADIUS = 12;

        private static Font base;
        private static Font medium;

        static synchronized Font font() {
            if (base == null) load();
            return base;
        }

        static synchronized Font fontMedium() {
            if (medium == null) load();
            return medium;
        }

        private static void load() {
            base = new Font("Microsoft YaHei", Font.PLAIN, 13);
            medium = new Font("Microsoft YaHei", Font.BOLD, 13);
            try (InputStream in = VantaPc.class.getResourceAsStream("/vanta/fonts/PingFangSC-Regular.ttf")) {
                if (in != null) base = Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(Font.PLAIN, 13f);
            } catch (Throwable ignored) {
            }
            try (InputStream in = VantaPc.class.getResourceAsStream("/vanta/fonts/PingFangSC-Medium.ttf")) {
                if (in != null) medium = Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(Font.BOLD, 13f);
            } catch (Throwable ignored) {
            }
        }

        static Font font(float size) {
            return font().deriveFont(size);
        }

        static Font fontMedium(float size) {
            return fontMedium().deriveFont(size);
        }

        static void aa(Graphics2D g) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }

        static void fill(Graphics2D g, Color c, int x, int y, int w, int h, int r) {
            g.setColor(c);
            g.fill(new RoundRectangle2D.Float(x, y, w, h, r, r));
        }

        static void border(Graphics2D g, Color c, int x, int y, int w, int h, int r) {
            g.setColor(c);
            g.setStroke(new BasicStroke(1f));
            g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, r, r));
        }

        static BufferedImage image(String name) {
            try (InputStream in = VantaPc.class.getResourceAsStream("/vanta/bg/" + name)) {
                return in == null ? null : ImageIO.read(in);
            } catch (Throwable t) {
                return null;
            }
        }

        static BufferedImage cover(BufferedImage src, int w, int h) {
            if (src == null || w <= 0 || h <= 0) return null;
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            aa(g);
            double s = Math.max(w / (double) src.getWidth(), h / (double) src.getHeight());
            int dw = (int) Math.ceil(src.getWidth() * s);
            int dh = (int) Math.ceil(src.getHeight() * s);
            g.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            g.dispose();
            return out;
        }
    }

    /* ---------------- 基础控件 ---------------- */

    static final class Card extends JPanel {
        private boolean grow;

        Card() {
            setOpaque(false);
            setLayout(new BorderLayout());
            setBorder(new EmptyBorder(16, 16, 16, 16));
        }

        /** 允许纵向拉伸；默认卡片只占自身内容高度，避免被 BoxLayout 拉变形。 */
        Card grow() {
            grow = true;
            return this;
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, grow ? Integer.MAX_VALUE : p.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            Theme.fill(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), Theme.CARD_RADIUS);
            Theme.border(g2, Theme.STROKE, 0, 0, getWidth(), getHeight(), Theme.CARD_RADIUS);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    static final class PillButton extends JComponent {
        enum Kind { PRIMARY, SECONDARY, DANGER, GHOST }

        private String text;
        private final Kind kind;
        private boolean hover;
        private boolean pressed;
        private Runnable action;

        PillButton(String text, Kind kind) {
            this.text = text;
            this.kind = kind;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(Theme.fontMedium(13.5f));
            setPreferredSize(new Dimension(110, 36));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    pressed = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    pressed = true;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    pressed = false;
                    repaint();
                    if (hover && action != null && isEnabled()) action.run();
                }
            });
        }

        PillButton onClick(Runnable r) {
            this.action = r;
            return this;
        }

        /** 按钮尺寸固定，纵向 BoxLayout 里不会被拉长。 */
        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        void setText(String t) {
            this.text = t;
            repaint();
        }

        @Override
        public void setEnabled(boolean en) {
            super.setEnabled(en);
            setCursor(en ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int h = getHeight();
            Color fill;
            Color fg;
            switch (kind) {
                case PRIMARY:
                    fill = hover ? Theme.ACCENT_2 : Theme.ACCENT;
                    fg = Theme.ACCENT_FG;
                    break;
                case DANGER:
                    fill = pressed ? new Color(0x4A2626) : Theme.DANGER_BG;
                    fg = new Color(0xF0C9C9);
                    break;
                case GHOST:
                    fill = hover ? new Color(0x232932) : new Color(0x00000000);
                    fg = Theme.TEXT_DIM;
                    break;
                default:
                    fill = pressed ? Theme.SURFACE : (hover ? new Color(0x2A3038) : Theme.SURFACE_2);
                    fg = Theme.TEXT;
                    break;
            }
            if (!isEnabled()) {
                fill = new Color(0x1C2229);
                fg = Theme.TEXT_FAINT;
            }
            Theme.fill(g2, fill, 0, 0, getWidth(), h, h);
            if (kind == Kind.DANGER) Theme.border(g2, new Color(0x6E3A3A), 0, 0, getWidth(), h, h);
            g2.setFont(Theme.fontMedium(13.5f));
            g2.setColor(fg);
            int tw = g2.getFontMetrics().stringWidth(text);
            g2.drawString(text, (getWidth() - tw) / 2, (h + g2.getFontMetrics().getAscent()) / 2 - 2);
            g2.dispose();
        }
    }

    static final class Segmented extends JComponent {
        private final String[] labels;
        private int selected;
        private Runnable onChange;

        Segmented(String[] labels, int initial) {
            this.labels = labels;
            this.selected = initial;
            setPreferredSize(new Dimension(240, 38));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    int idx = e.getX() * labels.length / Math.max(1, getWidth());
                    setSelected(Math.max(0, Math.min(labels.length - 1, idx)));
                }
            });
        }

        Segmented onChange(Runnable r) {
            this.onChange = r;
            return this;
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        int selected() {
            return selected;
        }

        void setSelected(int idx) {
            if (idx == selected) return;
            selected = idx;
            repaint();
            if (onChange != null) onChange.run();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            Theme.fill(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), getHeight());
            int pad = 4;
            int segW = (getWidth() - pad * 2) / labels.length;
            for (int i = 0; i < labels.length; i++) {
                int x = pad + i * segW;
                if (i == selected) {
                    Theme.fill(g2, Theme.ACCENT, x, pad, segW, getHeight() - pad * 2, getHeight() - pad * 2);
                }
                g2.setFont(Theme.fontMedium(12.5f));
                g2.setColor(i == selected ? Theme.ACCENT_FG : Theme.TEXT_DIM);
                int tw = g2.getFontMetrics().stringWidth(labels[i]);
                g2.drawString(labels[i], x + (segW - tw) / 2,
                        (getHeight() + g2.getFontMetrics().getAscent()) / 2 - 2);
            }
            g2.dispose();
        }
    }

    static final class RoundField extends JTextField {
        RoundField(String text, int cols) {
            super(text, cols);
            setOpaque(false);
            setFont(Theme.font(13.5f));
            setForeground(Theme.TEXT);
            setCaretColor(Theme.ACCENT);
            setBorder(new EmptyBorder(8, 12, 8, 12));
            setPreferredSize(new Dimension(110, 36));
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            Theme.fill(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), Theme.ROW_RADIUS);
            Theme.border(g2, hasFocus() ? Theme.ACCENT : Theme.STROKE, 0, 0, getWidth(), getHeight(),
                    Theme.ROW_RADIUS);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 自绘复选框（金色勾）。 */
    static final class Check extends JComponent {
        private final String text;
        private boolean checked;
        private Runnable onChange;

        Check(String text, boolean init) {
            this.text = text;
            this.checked = init;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    checked = !checked;
                    repaint();
                    if (onChange != null) onChange.run();
                }
            });
        }

        Check onChange(Runnable r) {
            this.onChange = r;
            return this;
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean v) {
            checked = v;
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            int w = getFontMetrics(Theme.font(12.5f)).stringWidth(text) + 34;
            return new Dimension(w, 22);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int s = 16;
            int y = (getHeight() - s) / 2;
            Theme.fill(g2, checked ? Theme.ACCENT : Theme.SURFACE, 0, y, s, s, 5);
            Theme.border(g2, checked ? Theme.ACCENT : Theme.STROKE, 0, y, s, s, 5);
            if (checked) {
                g2.setColor(Theme.ACCENT_FG);
                g2.setStroke(new BasicStroke(2f));
                g2.drawLine(4, y + 8, 7, y + 11);
                g2.drawLine(7, y + 11, 12, y + 4);
            }
            g2.setFont(Theme.font(12.5f));
            g2.setColor(Theme.TEXT);
            g2.drawString(text, s + 8, (getHeight() + g2.getFontMetrics().getAscent()) / 2 - 2);
            g2.dispose();
        }
    }

    /** 画面控件：等比居中显示 JPEG。 */
    static final class VideoPanel extends JPanel {
        private BufferedImage image;
        private String hint = "等待画面…";

        VideoPanel() {
            setOpaque(false);
            setPreferredSize(new Dimension(800, 480));
        }

        void setImage(BufferedImage img) {
            image = img;
            repaint();
        }

        void setHint(String h) {
            hint = h;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D clip = new RoundRectangle2D.Float(0, 0, w, h, 14, 14);
            g2.setClip(clip);
            g2.setColor(new Color(0x080B0F));
            g2.fillRect(0, 0, w, h);
            if (image == null) {
                BufferedImage bg = Theme.cover(Theme.image("bg05.jpg"), w, h);
                if (bg != null) {
                    g2.drawImage(bg, 0, 0, null);
                    g2.setColor(new Color(0, 0, 0, 150));
                    g2.fillRect(0, 0, w, h);
                }
                g2.setFont(Theme.fontMedium(13f));
                g2.setColor(Theme.ACCENT);
                g2.drawString("被控端画面", 24, h - 74);
                g2.setFont(Theme.fontMedium(20f));
                g2.setColor(Theme.TEXT);
                g2.drawString("连接后这里显示手机屏幕", 24, h - 44);
                g2.setFont(Theme.font(12f));
                g2.setColor(new Color(0xD9F3EFE6, true));
                g2.drawString(hint, 24, h - 18);
            } else {
                double s = Math.min(w / (double) image.getWidth(), h / (double) image.getHeight());
                int dw = (int) (image.getWidth() * s);
                int dh = (int) (image.getHeight() * s);
                g2.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            }
            g2.setClip(null);
            Theme.border(g2, Theme.STROKE, 0, 0, w, h, 14);
            g2.dispose();
        }

        int[] toRemote(int mx, int my, int rw, int rh) {
            if (image == null) return new int[]{0, 0};
            double s = Math.min(getWidth() / (double) image.getWidth(),
                    getHeight() / (double) image.getHeight());
            int dw = (int) (image.getWidth() * s);
            int dh = (int) (image.getHeight() * s);
            int ox = (getWidth() - dw) / 2;
            int oy = (getHeight() - dh) / 2;
            return new int[]{
                    (int) Math.max(0, Math.min(rw, (mx - ox) / s)),
                    (int) Math.max(0, Math.min(rh, (my - oy) / s))
            };
        }
    }

    /* ============================================================ */
    /*                ffmpeg 解码（H.264 / H.265 → JPEG）            */
    /* ============================================================ */

    /**
     * 用本机 ffmpeg 把手机发来的 H.264/H.265 码流解成 JPEG 帧。
     *
     * 为什么这么绕：纯 Java 没有可靠的硬件解码器，但 ffmpeg 有。
     * 手机仍然只发 H.264（4-8 Mbps / 30fps），PC 本地用 ffmpeg 转 MJPEG，
     * Java 侧只负责画图 —— 带宽比 JPEG 直传低一个数量级，帧率还更高。
     *
     * ffmpeg 参数：-f h264/hevc 从 stdin 读 Annex-B → image2pipe 输出连续 JPEG 帧。
     */
    static final class FfmpegDecoder {
        interface Sink {
            void onFrame(BufferedImage img);

            void onLog(String msg);
        }

        private final Sink sink;
        private final String ffmpegPath;
        private Process proc;
        private java.io.OutputStream stdin;
        private Thread reader;
        private volatile boolean running;
        private volatile String codec = "h264";
        private final ExecutorService decode = Executors.newSingleThreadExecutor();

        FfmpegDecoder(String ffmpegPath, Sink sink) {
            this.ffmpegPath = ffmpegPath;
            this.sink = sink;
        }

        boolean start() {
            stop();
            try {
                java.util.List<String> cmd = new java.util.ArrayList<>();
                cmd.add(ffmpegPath);
                cmd.add("-hide_banner");
                cmd.add("-loglevel");
                cmd.add("error");
                cmd.add("-fflags");
                cmd.add("nobuffer");
                cmd.add("-flags");
                cmd.add("low_delay");
                cmd.add("-f");
                cmd.add(codec);
                cmd.add("-i");
                cmd.add("pipe:0");
                cmd.add("-f");
                cmd.add("image2pipe");
                cmd.add("-c:v");
                cmd.add("mjpeg");
                cmd.add("-q:v");
                cmd.add("6");
                cmd.add("pipe:1");
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(false);
                proc = pb.start();
                stdin = proc.getOutputStream();
                running = true;
                startReader(proc.getInputStream());
                startErrReader(proc.getErrorStream());
                sink.onLog("ffmpeg 解码已启动（" + ffmpegPath + "）");
                return true;
            } catch (Throwable t) {
                sink.onLog("ffmpeg 启动失败: " + t.getMessage());
                stop();
                return false;
            }
        }

        void setCodec(String c) {
            if (c == null || c.equals(codec)) return;
            codec = c;
            if (running) start(); // 换编码要重启管道
        }

        void feed(byte[] data) {
            if (!running || stdin == null || data == null || data.length == 0) return;
            try {
                stdin.write(data);
                stdin.flush();
            } catch (Throwable t) {
                stop();
            }
        }

        boolean isRunning() {
            return running;
        }

        void stop() {
            running = false;
            try {
                if (stdin != null) stdin.close();
            } catch (Throwable ignored) {
            }
            stdin = null;
            Process p = proc;
            proc = null;
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            Thread t = reader;
            reader = null;
            if (t != null) t.interrupt();
        }

        private void startReader(final java.io.InputStream in) {
            reader = new Thread(() -> {
                byte[] buf = new byte[64 * 1024];
                java.io.ByteArrayOutputStream frame = new java.io.ByteArrayOutputStream(200 * 1024);
                boolean inFrame = false;
                try {
                    int n;
                    while (running && (n = in.read(buf)) > 0) {
                        for (int i = 0; i < n; i++) {
                            int b = buf[i] & 0xFF;
                            if (!inFrame) {
                                if (b == 0xFF) {
                                    frame.write(b);
                                    inFrame = true;
                                }
                            } else {
                                frame.write(b);
                                int len = frame.size();
                                if (b == 0xD9 && len >= 2) {
                                    byte[] prev = frame.toByteArray();
                                    if (prev[len - 2] == (byte) 0xFF) {
                                        final byte[] jpeg = prev;
                                        frame.reset();
                                        inFrame = false;
                                        decode.execute(() -> {
                                            try {
                                                BufferedImage img = ImageIO.read(
                                                        new ByteArrayInputStream(jpeg));
                                                if (img != null && sink != null) sink.onFrame(img);
                                            } catch (Throwable ignored) {
                                            }
                                        });
                                    }
                                }
                                if (frame.size() > 4 * 1024 * 1024) {
                                    frame.reset();
                                    inFrame = false;
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }, "vanta-ffmpeg-out");
            reader.setDaemon(true);
            reader.start();
        }

        private void startErrReader(final java.io.InputStream err) {
            Thread t = new Thread(() -> {
                try {
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(err, "UTF-8"));
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.trim().length() > 0 && sink != null) sink.onLog("ffmpeg: " + line.trim());
                    }
                } catch (Throwable ignored) {
                }
            }, "vanta-ffmpeg-err");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 找一个可用的 ffmpeg：程序目录 → 工作目录 → tools\ffmpeg → PATH。 */
    static String findFfmpeg() {
        String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "ffmpeg.exe" : "ffmpeg";
        java.util.List<String> candidates = new java.util.ArrayList<>();
        try {
            String appHome = System.getProperty("jpackage.app-path");
            if (appHome != null) {
                File appDir = new File(appHome).getParentFile();
                if (appDir != null) {
                    candidates.add(new File(appDir, exe).getAbsolutePath());
                    candidates.add(new File(appDir, "app/" + exe).getAbsolutePath());
                }
            }
        } catch (Throwable ignored) {
        }
        candidates.add(new File(exe).getAbsolutePath());
        candidates.add(new File("tools/ffmpeg/bin/" + exe).getAbsolutePath());
        candidates.add(new File("tools/ffmpeg/" + exe).getAbsolutePath());
        for (String c : candidates) {
            if (new File(c).isFile()) return c;
        }
        // PATH 里找
        try {
            Process p = new ProcessBuilder(exe, "-version").redirectErrorStream(true).start();
            p.getInputStream().close();
            if (p.waitFor() == 0) return exe;
        } catch (Throwable ignored) {
        }
        return null;
    }
    /* ============================================================ */
    /*                         外壳 / 导航                          */
    /* ============================================================ */

    static final class Shell extends JPanel {
        private final Session session = new Session();
        private final CardLayout cards = new CardLayout();
        private final JPanel deck = new JPanel(cards);
        private final Sidebar sidebar;

        private final ConnectView connectView = new ConnectView(session);
        private final SessionView sessionView = new SessionView(session);
        private final RecentView recentView = new RecentView(session);
        private final FilesView filesView = new FilesView(session);
        private final SettingsView settingsView = new SettingsView(session);

        Shell() {
            setLayout(new BorderLayout());
            setBackground(Theme.BG);

            sidebar = new Sidebar(index -> show(index));
            add(sidebar, BorderLayout.WEST);

            deck.setOpaque(false);
            deck.add(connectView, "connect");
            deck.add(sessionView, "session");
            deck.add(recentView, "recent");
            deck.add(filesView, "files");
            deck.add(settingsView, "settings");
            add(deck, BorderLayout.CENTER);

            session.setListener(new Session.Listener() {
                @Override
                public void onConnected(String dev, int w, int h) {
                    connectView.onConnected(dev, w, h);
                    sessionView.onConnected(dev, w, h);
                    show(0);
                }

                @Override
                public void onClosed(String reason) {
                    connectView.onClosed(reason);
                    sessionView.onClosed(reason);
                    filesView.onClosed();
                }

                @Override
                public void onJpeg(BufferedImage img) {
                    sessionView.onJpeg(img);
                }

                @Override
                public void onStats(int fps, int kbps) {
                    sessionView.onStats(fps, kbps);
                }

                @Override
                public void onLog(String msg) {
                    connectView.log(msg);
                    sessionView.log(msg);
                    recentView.log(msg);
                    filesView.log(msg);
                }

                @Override
                public void onFileList(String path, List<String[]> rows) {
                    filesView.onFileList(path, rows);
                }

                @Override
                public void onPullBegin(String name, long size) {
                    filesView.onPullBegin(name, size);
                }

                @Override
                public void onPullChunk(byte[] data) {
                }

                @Override
                public void onPullEnd() {
                    filesView.onPullEnd();
                }

                @Override
                public void onPullError(String msg) {
                    filesView.onPullError(msg);
                }

                @Override
                public void onClip(String text) {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(new StringSelection(text), null);
                    filesView.onClipRead(text);
                }
            });

            show(0);
        }

        /** 0=连接/会话 1=最近连接 2=文件 3=设置 */
        void show(int index) {
            switch (index) {
                case 1:
                    cards.show(deck, "recent");
                    recentView.refresh();
                    break;
                case 2:
                    cards.show(deck, "files");
                    if (session.isConnected()) filesView.refresh();
                    break;
                case 3:
                    cards.show(deck, "settings");
                    break;
                default:
                    cards.show(deck, session.isConnected() ? "session" : "connect");
                    break;
            }
            sidebar.setActive(index);
        }

        void shutdown() {
            session.disconnect("退出");
            session.shutdownHost();
        }
    }

    static final class Sidebar extends JPanel {
        interface Pick {
            void onPick(int index);
        }

        private final String[] items = {"连接", "最近连接", "文件", "设置"};
        private int active;

        Sidebar(final Pick pick) {
            setPreferredSize(new Dimension(196, 0));
            setBackground(new Color(0x121821));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    for (int i = 0; i < items.length; i++) {
                        if (itemRect(i).contains(e.getPoint())) {
                            pick.onPick(i);
                            return;
                        }
                    }
                }
            });
        }

        void setActive(int index) {
            active = index;
            repaint();
        }

        private Rectangle itemRect(int i) {
            return new Rectangle(14, 96 + i * 46, getWidth() - 28, 38);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            g2.setColor(new Color(0x121821));
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setColor(new Color(0x1E2530));
            g2.drawLine(getWidth() - 1, 0, getWidth() - 1, getHeight());

            g2.setFont(Theme.fontMedium(11f));
            g2.setColor(Theme.ACCENT);
            g2.drawString("VANTA", 20, 40);
            g2.setFont(Theme.fontMedium(19f));
            g2.setColor(Theme.TEXT);
            g2.drawString("远程控制", 20, 66);

            for (int i = 0; i < items.length; i++) {
                Rectangle r = itemRect(i);
                if (i == active) {
                    Theme.fill(g2, new Color(0x232A34), r.x, r.y, r.width, r.height, 10);
                    g2.setColor(Theme.ACCENT);
                    g2.fillRoundRect(r.x - 8, r.y + 9, 3, r.height - 18, 3, 3);
                }
                g2.setFont(i == active ? Theme.fontMedium(13f) : Theme.font(13f));
                g2.setColor(i == active ? Theme.TEXT : Theme.TEXT_DIM);
                g2.drawString(items[i], r.x + 14, r.y + 24);
            }

            g2.setFont(Theme.font(11f));
            g2.setColor(Theme.TEXT_FAINT);
            g2.drawString("桌面版 · 主控端", 20, getHeight() - 40);
            g2.drawString("v" + VERSION, 20, getHeight() - 22);
            g2.dispose();
        }
    }

    /* ============================================================ */
    /*                        连接会话状态                           */
    /* ============================================================ */

    static final class Session {
        interface Listener {
            void onConnected(String dev, int w, int h);

            void onClosed(String reason);

            void onJpeg(BufferedImage img);

            void onStats(int fps, int kbps);

            void onLog(String msg);

            void onFileList(String path, List<String[]> rows);

            void onPullBegin(String name, long size);

            void onPullChunk(byte[] data);

            void onPullEnd();

            void onPullError(String msg);

            void onClip(String text);
        }

        interface HostState {
            void onHostState(String msg);
        }

        static final class Entry {
            String host;
            String pin;
            boolean relay;
            String deviceCode;
            long at;
        }

        private volatile Link link;
        private volatile boolean connected;
        private volatile String device = "";
        private volatile int remoteW = 1600;
        private volatile int remoteH = 900;
        private volatile int hostFrameW = 1600;
        private volatile int hostFrameH = 900;
        private Listener listener;

        private final ExecutorService decode = Executors.newSingleThreadExecutor();
        private final List<Entry> recent = new ArrayList<>();

        private volatile boolean hostRunning;
        private volatile String hostPin = "";
        private Thread hostThread;
        private Thread hostCapture;
        private java.net.ServerSocket hostServer;
        private Robot robot;
        private volatile Link hostLink;
        private HostState hostState;

        private java.io.FileOutputStream pullOut;
        private long pullGot;
        /** 画面解码：ffmpeg 解 H.264/H.265，失败自动回退 JPEG 直传 */
        private FfmpegDecoder ffmpeg;
        private volatile boolean useFfmpeg;
        private volatile String decodeMode = decodePreference();
        private volatile String ffmpegPath = findFfmpeg();

        void setListener(Listener l) {
            listener = l;
        }

        void setHostState(HostState s) {
            hostState = s;
        }

        boolean isConnected() {
            return connected;
        }

        int remoteW() {
            return remoteW;
        }

        int remoteH() {
            return remoteH;
        }

        List<Entry> recent() {
            return recent;
        }

        void rememberLan(String host, String pin) {
            Entry e = new Entry();
            e.host = host;
            e.pin = pin;
            e.relay = false;
            e.at = System.currentTimeMillis();
            addRecent(e);
        }

        void rememberRelay(String host, String deviceCode, String pin) {
            Entry e = new Entry();
            e.host = host;
            e.deviceCode = deviceCode;
            e.pin = pin;
            e.relay = true;
            e.at = System.currentTimeMillis();
            addRecent(e);
        }

        private void addRecent(Entry e) {
            synchronized (recent) {
                recent.removeIf(x -> x.relay == e.relay && eq(x.host, e.host));
                recent.add(0, e);
                while (recent.size() > 8) recent.remove(recent.size() - 1);
            }
        }

        private static boolean eq(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }

        void clearRecent() {
            synchronized (recent) {
                recent.clear();
            }
        }

        void log(String msg) {
            if (listener != null) listener.onLog(msg);
        }

        /* ---------------- 连接 ---------------- */

        void connect(final String host, final int port, final String pin, final boolean relay,
                     final String deviceCode, final boolean tls) {
            disconnect(null);
            new Thread(() -> {
                Link l = null;
                try {
                    java.net.Socket s;
                    if (relay) {
                        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
                        s = o.socket;
                        RelayClient.pair(s, "ctrl", deviceCode, pin, "vanta-pc", 20000);
                    } else {
                        s = new java.net.Socket();
                        s.connect(new java.net.InetSocketAddress(host, port), 8000);
                    }
                    s.setTcpNoDelay(true);
                    l = new Link(s);
                    l.setTimeout(8000);
                    l.send(Proto.T_HELLO, new Link.W().i(Proto.VERSION).utf("VANTA PC").utf(pin).toByteArray());
                    Link.Frame f = l.read();
                    if (f.type != Proto.T_HELLO_RESP) throw new java.io.IOException("握手响应异常");
                    Link.R r = new Link.R(f.data);
                    int st = r.i();
                    String dev = r.utf();
                    r.i();
                    int w = r.i();
                    int h = r.i();
                    r.i();
                    String msg = r.utf();
                    if (st != Proto.ST_OK) throw new java.io.IOException(Proto.statusName(st) + " " + msg);
                    l.setTimeout(0);
                    link = l;
                    connected = true;
                    device = dev;
                    remoteW = w;
                    remoteH = h;
                    if (relay) rememberRelay(host, deviceCode, pin);
                    else rememberLan(host, pin);
                    if (listener != null) listener.onConnected(dev, w, h);
                    // 选画面模式：能拿到 ffmpeg 就解 H.264/H.265，否则 JPEG 直传
                    boolean wantFfmpeg = !"jpeg".equals(decodeMode) && ffmpegPath != null;
                    useFfmpeg = false;
                    if (wantFfmpeg) {
                        ffmpeg = new FfmpegDecoder(ffmpegPath, new FfmpegDecoder.Sink() {
                            @Override
                            public void onFrame(BufferedImage img) {
                                if (listener != null) listener.onJpeg(img);
                            }

                            @Override
                            public void onLog(String msg) {
                                log(msg);
                            }
                        });
                        useFfmpeg = ffmpeg.start();
                        if (!useFfmpeg) {
                            log("ffmpeg 不可用，回退 JPEG 直传");
                            ffmpeg = null;
                        }
                    } else if (ffmpegPath == null) {
                        log("没找到 ffmpeg（可放到程序目录或 PATH），使用 JPEG 直传");
                    }
                    log(useFfmpeg ? "画面模式：H.264/H.265 → ffmpeg 解码" : "画面模式：JPEG 直传");
                    l.send(Proto.T_VIDEO_FMT, new Link.W().i(useFfmpeg ? 0 : 2).toByteArray());
                    readLoop(l);
                } catch (Throwable t) {
                    log("连接失败: " + t.getMessage());
                    connected = false;
                    if (listener != null) listener.onClosed("连接失败: " + t.getMessage());
                    try {
                        if (l != null) l.close();
                    } catch (Throwable ignored) {
                    }
                }
            }, "vanta-connect").start();
        }

        void disconnect(String reason) {
            boolean was = connected;
            connected = false;
            Link l = link;
            link = null;
            if (l != null) {
                try {
                    l.send(Proto.T_BYE, new byte[0]);
                } catch (Throwable ignored) {
                }
                l.close();
            }
            stopFfmpeg();
            if (was && listener != null) listener.onClosed(reason == null ? "已断开" : reason);
        }

        private void stopFfmpeg() {
            useFfmpeg = false;
            FfmpegDecoder d = ffmpeg;
            ffmpeg = null;
            if (d != null) d.stop();
        }

        String decodeMode() {
            return decodeMode;
        }

        void setDecodeMode(String mode) {
            decodeMode = mode;
            java.util.prefs.Preferences.userNodeForPackage(VantaPc.class)
                    .put("decodeMode", mode);
        }

        String ffmpegPath() {
            return ffmpegPath;
        }

        void rescanFfmpeg() {
            ffmpegPath = findFfmpeg();
        }

        static String decodePreference() {
            try {
                return java.util.prefs.Preferences.userNodeForPackage(VantaPc.class)
                        .get("decodeMode", "auto");
            } catch (Throwable t) {
                return "auto";
            }
        }

        private void readLoop(Link l) {
            try {
                while (connected) {
                    Link.Frame f = l.read();
                    Link.R r = new Link.R(f.data);
                    switch (f.type) {
                        case Proto.T_JPEG_FRAME: {
                            final int w = r.i();
                            final int h = r.i();
                            r.l();
                            final byte[] jpeg = r.bytes();
                            remoteW = w;
                            remoteH = h;
                            decode.execute(() -> {
                                try {
                                    BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
                                    if (img != null && listener != null) listener.onJpeg(img);
                                } catch (Throwable ignored) {
                                }
                            });
                            break;
                        }
                        case Proto.T_VIDEO_CONFIG: {
                            int codec = r.i();
                            int vw = r.i();
                            int vh = r.i();
                            r.i();
                            byte[] csd0 = r.bytes();
                            byte[] csd1 = r.bytes();
                            remoteW = vw;
                            remoteH = vh;
                            if (useFfmpeg && ffmpeg != null) {
                                ffmpeg.setCodec(codec == Proto.CODEC_HEVC ? "hevc" : "h264");
                                ffmpeg.feed(csd0);
                                ffmpeg.feed(csd1);
                            } else {
                                log("对端在发编码流画面，PC 无解码器，已再次请求 JPEG");
                                l.send(Proto.T_VIDEO_FMT, new Link.W().i(2).toByteArray());
                            }
                            break;
                        }
                        case Proto.T_VIDEO_DATA: {
                            long pts = r.l();
                            r.i();
                            byte[] au = r.bytes();
                            if (useFfmpeg && ffmpeg != null) {
                                ffmpeg.feed(au);
                            }
                            break;
                        }
                        case Proto.T_STATS: {
                            int fps = r.i();
                            int kbps = r.i();
                            if (listener != null) listener.onStats(fps, kbps);
                            break;
                        }
                        case Proto.T_LOG:
                            log("对端: " + r.utf());
                            break;
                        case Proto.T_CLIP_DATA: {
                            String text = r.utf();
                            if (listener != null) listener.onClip(text);
                            break;
                        }
                        case Proto.T_FILE_LIST_RESP: {
                            String path = r.utf();
                            int n = r.i();
                            List<String[]> rows = new ArrayList<>();
                            for (int i = 0; i < n; i++) {
                                String name = r.utf();
                                long size = r.l();
                                boolean dir = (r.i() & 1) != 0;
                                rows.add(new String[]{name, String.valueOf(size), dir ? "1" : "0"});
                            }
                            if (listener != null) listener.onFileList(path, rows);
                            break;
                        }
                        case Proto.T_FILE_PULL_BEGIN: {
                            String name = r.utf();
                            long size = r.l();
                            startPull(name);
                            if (listener != null) listener.onPullBegin(name, size);
                            break;
                        }
                        case Proto.T_FILE_PULL_CHUNK: {
                            writePull(f.data);
                            if (listener != null) listener.onPullChunk(f.data);
                            break;
                        }
                        case Proto.T_FILE_PULL_END:
                            finishPull();
                            if (listener != null) listener.onPullEnd();
                            break;
                        case Proto.T_FILE_PULL_ERR: {
                            String msg = r.utf();
                            finishPull();
                            if (listener != null) listener.onPullError(msg);
                            break;
                        }
                        case Proto.T_BYE:
                            throw new java.io.IOException("对端结束了会话");
                        default:
                            break;
                    }
                }
            } catch (Throwable t) {
                boolean was = connected;
                connected = false;
                stopFfmpeg();
                if (was) {
                    log("连接中断: " + t.getMessage());
                    if (listener != null) listener.onClosed("连接中断: " + t.getMessage());
                }
            }
        }

        /* ---------------- 控制指令 ---------------- */

        boolean send(int type, byte[] payload) {
            Link l = link;
            if (l == null) return false;
            try {
                l.send(type, payload);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        void touch(float x, float y, boolean down) {
            Link.W w = new Link.W();
            if (!down) w.i(0);
            else w.i(1).i(0).f(x).f(y);
            send(Proto.T_TOUCH, w.toByteArray());
        }

        void key(int code) {
            send(Proto.T_KEY, new Link.W().i(code).i(0).toByteArray());
            send(Proto.T_KEY, new Link.W().i(code).i(1).toByteArray());
        }

        void text(String s) {
            send(Proto.T_TEXT, new Link.W().utf(s).toByteArray());
        }

        void quality(int bitrate, int divisor) {
            send(Proto.T_QUALITY, new Link.W().i(bitrate).i(divisor).toByteArray());
            log("画质：" + (bitrate / 1000000) + " Mbps · "
                    + (divisor == 1 ? "原始分辨率" : "1/" + divisor + " 分辨率"));
        }

        void codec(int codec) {
            send(Proto.T_CODEC_REQ, new Link.W().i(codec).toByteArray());
            log("请求编码：" + (codec == Proto.CODEC_HEVC ? "H.265" : "H.264"));
        }

        void audio(boolean on) {
            send(Proto.T_AUDIO_ON, new Link.W().i(on ? 1 : 0).toByteArray());
            log(on ? "请求转发声音" : "关闭声音转发");
        }

        void clipSet(String text) {
            send(Proto.T_CLIP_SET, new Link.W().utf(text).toByteArray());
        }

        void clipGet() {
            send(Proto.T_CLIP_GET, new byte[0]);
        }

        void listFiles(String path) {
            send(Proto.T_FILE_LIST_REQ, new Link.W().utf(path == null ? "" : path).toByteArray());
        }

        void pullFile(String path) {
            send(Proto.T_FILE_PULL_REQ, new Link.W().utf(path).toByteArray());
        }

        void pushFile(File file) {
            new Thread(() -> {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(file);
                    send(Proto.T_FILE_BEGIN, new Link.W().utf(file.getName()).l(file.length()).toByteArray());
                    byte[] buf = new byte[48 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        send(Proto.T_FILE_CHUNK, new Link.W().bytes(Arrays.copyOf(buf, n)).toByteArray());
                    }
                    in.close();
                    send(Proto.T_FILE_END, new byte[0]);
                    log("已推送 " + file.getName() + "（" + (file.length() / 1024) + " KB）");
                } catch (Throwable t) {
                    log("推送失败: " + t.getMessage());
                }
            }, "vanta-push").start();
        }

        /* ---------------- 拉取文件到本机 ---------------- */

        private void startPull(String name) {
            try {
                File dir = new File(System.getProperty("user.home"), "Downloads/VANTA");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, name);
                int i = 1;
                while (out.exists()) out = new File(dir, "(" + (i++) + ")" + name);
                pullOut = new java.io.FileOutputStream(out);
                pullGot = 0;
            } catch (Throwable t) {
                pullOut = null;
            }
        }

        private void writePull(byte[] data) {
            if (pullOut == null) return;
            try {
                pullOut.write(data);
                pullGot += data.length;
            } catch (Throwable ignored) {
            }
        }

        private void finishPull() {
            if (pullOut != null) {
                try {
                    pullOut.close();
                } catch (Throwable ignored) {
                }
                pullOut = null;
            }
        }

        /* ---------------- 被手机控制（PC 作为被控端） ---------------- */

        void startHost(int port) {
            if (hostRunning) return;
            try {
                robot = new Robot();
            } catch (Throwable t) {
                log("无法创建 Robot：" + t.getMessage());
                return;
            }
            hostPin = String.format("%06d", new Random().nextInt(900000) + 100000);
            try {
                hostServer = new java.net.ServerSocket(port);
            } catch (Throwable t) {
                log("监听失败: " + t.getMessage());
                return;
            }
            hostRunning = true;
            notifyHost("监听中 · 端口 " + port + " · PIN " + hostPin);
            log("开始监听 " + port + "，PIN " + hostPin);
            hostThread = new Thread(() -> {
                while (hostRunning) {
                    try {
                        java.net.Socket s = hostServer.accept();
                        s.setTcpNoDelay(true);
                        new Thread(() -> serve(s), "vanta-serve").start();
                    } catch (Throwable t) {
                        return;
                    }
                }
            }, "vanta-accept");
            hostThread.setDaemon(true);
            hostThread.start();
        }

        void stopHost() {
            hostRunning = false;
            stopHostCapture();
            Link l = hostLink;
            hostLink = null;
            if (l != null) l.close();
            java.net.ServerSocket ss = hostServer;
            hostServer = null;
            if (ss != null) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
            }
            notifyHost("已停止");
        }

        void shutdownHost() {
            stopHost();
        }

        String hostPin() {
            return hostPin;
        }

        boolean hostRunning() {
            return hostRunning;
        }

        private void notifyHost(String msg) {
            if (hostState != null) hostState.onHostState(msg);
        }

        private void serve(java.net.Socket sock) {
            Link l = null;
            try {
                l = new Link(sock);
                l.setTimeout(15000);
                Link.Frame f = l.read();
                if (f.type != Proto.T_HELLO) {
                    sock.close();
                    return;
                }
                Link.R r = new Link.R(f.data);
                r.i();
                String name = r.utf();
                String given = r.utf();
                Link.W resp = new Link.W();
                if (!hostPin.equals(given)) {
                    resp.i(Proto.ST_BAD_PIN).utf("").i(0).i(0).i(0).i(0).utf("PIN 错误");
                    l.send(Proto.T_HELLO_RESP, resp.toByteArray());
                    log("拒绝 " + name + "：PIN 错误");
                    sock.close();
                    return;
                }
                Dimension sc = Toolkit.getDefaultToolkit().getScreenSize();
                resp.i(Proto.ST_OK).utf("PC " + System.getProperty("user.name"))
                        .i(0).i(sc.width).i(sc.height).i(0).utf("ok");
                l.send(Proto.T_HELLO_RESP, resp.toByteArray());
                l.setTimeout(0);
                hostLink = l;
                hostFrameW = sc.width;
                hostFrameH = sc.height;
                notifyHost("正在被控制 · " + name);
                log("控制端 " + name + " 已接入");
                startHostCapture(l, sc);
                hostInputLoop(l, sc);
            } catch (Throwable t) {
                log("会话结束: " + t.getMessage());
            } finally {
                stopHostCapture();
                if (l != null) l.close();
                hostLink = null;
                notifyHost(hostRunning ? "监听中 · 等待控制端" : "已停止");
            }
        }

        private void startHostCapture(final Link l, final Dimension sc) {
            stopHostCapture();
            hostCapture = new Thread(() -> {
                int maxW = Math.min(sc.width, 1600);
                long pts = 0;
                try {
                    while (hostRunning && hostLink == l) {
                        long t0 = System.currentTimeMillis();
                        BufferedImage shot = robot.createScreenCapture(new Rectangle(0, 0, sc.width, sc.height));
                        BufferedImage scaled = shot;
                        if (shot.getWidth() > maxW) {
                            int w = maxW;
                            int h = (int) (shot.getHeight() * (maxW / (double) shot.getWidth()));
                            scaled = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
                            Graphics2D g = scaled.createGraphics();
                            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                            g.drawImage(shot, 0, 0, w, h, null);
                            g.dispose();
                        }
                        hostFrameW = scaled.getWidth();
                        hostFrameH = scaled.getHeight();
                        byte[] jpeg = toJpeg(scaled, 0.55f);
                        if (jpeg != null) {
                            pts += 100000;
                            l.send(Proto.T_JPEG_FRAME, new Link.W()
                                    .i(hostFrameW).i(hostFrameH).l(pts).bytes(jpeg).toByteArray());
                        }
                        long dt = System.currentTimeMillis() - t0;
                        Thread.sleep(Math.max(0, 100 - dt));
                    }
                } catch (Throwable ignored) {
                }
            }, "vanta-capture");
            hostCapture.setDaemon(true);
            hostCapture.start();
        }

        private void stopHostCapture() {
            Thread t = hostCapture;
            hostCapture = null;
            if (t != null) t.interrupt();
        }

        private void hostInputLoop(Link l, Dimension sc) {
            try {
                while (hostRunning && hostLink == l) {
                    Link.Frame f = l.read();
                    Link.R r = new Link.R(f.data);
                    switch (f.type) {
                        case Proto.T_TOUCH: {
                            int n = r.i();
                            if (n <= 0) {
                                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                                break;
                            }
                            r.i();
                            float x = r.f();
                            float y = r.f();
                            int px = (int) (x / hostFrameW * sc.width);
                            int py = (int) (y / hostFrameH * sc.height);
                            robot.mouseMove(clamp(px, sc.width), clamp(py, sc.height));
                            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                            break;
                        }
                        case Proto.T_KEY: {
                            int code = r.i();
                            int action = r.i();
                            if (action != 0) break;
                            int vk = code == 4 ? KeyEvent.VK_ESCAPE
                                    : code == 3 ? KeyEvent.VK_HOME
                                    : code == 67 ? KeyEvent.VK_BACK_SPACE : KeyEvent.VK_TAB;
                            robot.keyPress(vk);
                            robot.keyRelease(vk);
                            break;
                        }
                        case Proto.T_TEXT: {
                            String text = r.utf();
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(text), null);
                            robot.keyPress(KeyEvent.VK_CONTROL);
                            robot.keyPress(KeyEvent.VK_V);
                            robot.keyRelease(KeyEvent.VK_V);
                            robot.keyRelease(KeyEvent.VK_CONTROL);
                            log("已输入文字 (" + text.length() + " 字)");
                            break;
                        }
                        case Proto.T_CLIP_SET: {
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(r.utf()), null);
                            log("对端写入剪贴板");
                            break;
                        }
                        case Proto.T_BYE:
                            return;
                        case Proto.T_PING:
                            l.send(Proto.T_PONG, new byte[0]);
                            break;
                        default:
                            break;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        private static int clamp(int v, int max) {
            return Math.max(0, Math.min(max - 1, v));
        }
    }

    /* ============================================================ */
    /*                        连接页                                 */
    /* ============================================================ */

    static final class ConnectView extends JPanel {
        private final Session session;
        private final RoundField hostField = new RoundField("192.168.1.23", 16);
        private final RoundField portField = new RoundField("8899", 6);
        private final RoundField deviceField = new RoundField("", 8);
        private final RoundField pinField = new RoundField("", 6);
        private final Check tlsCheck = new Check("使用 TLS 加密（建议开启）", true);
        private final PillButton connectBtn = new PillButton("连接", PillButton.Kind.PRIMARY);
        private final JLabel status = new JLabel("未连接");
        private final JLabel hint = new JLabel("同网段时填被控端显示的局域网 IP");
        private final Segmented mode;
        private final JTextArea logArea = new JTextArea();

        ConnectView(final Session session) {
            this.session = session;
            setLayout(new BorderLayout(0, 12));
            setBackground(Theme.BG);
            setBorder(new EmptyBorder(22, 24, 16, 24));

            JPanel left = new JPanel();
            left.setOpaque(false);
            left.setLayout(new javax.swing.BoxLayout(left, javax.swing.BoxLayout.Y_AXIS));

            JPanel head = new JPanel();
            head.setOpaque(false);
            head.setLayout(new javax.swing.BoxLayout(head, javax.swing.BoxLayout.Y_AXIS));
            head.add(lbl("连接被控端", 24f, Theme.TEXT, true));
            head.add(gap(6));
            head.add(lbl("看另一台手机的屏幕 · 局域网直连，或走公网中继", 12.5f, Theme.TEXT_DIM, false));
            head.add(gap(16));
            left.add(head);

            mode = new Segmented(new String[]{"局域网直连", "公网中继"}, 0);
            mode.setPreferredSize(new Dimension(300, 38));
            mode.onChange(() -> {
                boolean relay = mode.selected() == 1;
                deviceField.setEnabled(relay);
                hint.setText(relay ? "填中继地址、端口与设备码" : "同网段时填被控端显示的局域网 IP");
            });
            left.add(mode);
            left.add(gap(14));

            Card form = new Card();
            form.setLayout(new javax.swing.BoxLayout(form, javax.swing.BoxLayout.Y_AXIS));
            JPanel row1 = row();
            row1.add(field("被控端 IP", hostField, 260));
            row1.add(hgap(12));
            row1.add(field("端口", portField, 90));
            row1.add(hgap(12));
            row1.add(field("PIN", pinField, 110));
            form.add(row1);
            form.add(gap(12));
            JPanel row2 = row();
            row2.add(field("设备码（公网中继用）", deviceField, 180));
            row2.add(hgap(16));
            row2.add(tlsCheck);
            form.add(row2);
            form.add(gap(14));
            JPanel actions = row();
            actions.add(connectBtn);
            actions.add(hgap(12));
            status.setFont(Theme.font(12f));
            status.setForeground(Theme.WARN);
            actions.add(status);
            form.add(actions);
            form.add(gap(6));
            hint.setFont(Theme.font(11.5f));
            hint.setForeground(Theme.TEXT_FAINT);
            form.add(hint);
            left.add(form);
            left.add(gap(12));

            Card steps = new Card();
            steps.setLayout(new javax.swing.BoxLayout(steps, javax.swing.BoxLayout.Y_AXIS));
            steps.add(lbl("怎么开始", 13f, Theme.TEXT, true));
            for (String s : new String[]{
                    "被控端启动服务并允许 root",
                    "控制端填 IP＋PIN，或中继地址＋设备码",
                    "点「连接」，开始看屏幕"}) {
                steps.add(gap(6));
                steps.add(lbl("· " + s, 12f, Theme.TEXT_DIM, false));
            }
            steps.add(gap(10));
            steps.add(lbl("被控端需要 root：抓屏编码、触摸注入、系统声音、读取本机文件都依赖它。",
                    11.5f, Theme.TEXT_FAINT, false));
            left.add(steps);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(lbl("运行日志", 12.5f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(11f));
            logArea.setForeground(Theme.TEXT_DIM);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            logCard.add(ls, BorderLayout.CENTER);
            left.add(logCard.grow());

            JScrollPane sp = new JScrollPane(left);
            sp.setOpaque(false);
            sp.getViewport().setOpaque(false);
            sp.setBorder(null);
            sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            add(sp, BorderLayout.CENTER);

            connectBtn.onClick(() -> {
                if (session.isConnected()) {
                    session.disconnect("手动断开");
                    return;
                }
                String host = hostField.getText().trim();
                int port;
                try {
                    port = Integer.parseInt(portField.getText().trim());
                } catch (Exception e) {
                    status.setText("端口不是数字");
                    status.setForeground(Theme.DANGER);
                    return;
                }
                String pin = pinField.getText().trim();
                boolean relay = mode.selected() == 1;
                String device = deviceField.getText().trim();
                if (relay && device.isEmpty()) {
                    status.setText("中继模式需要设备码");
                    status.setForeground(Theme.DANGER);
                    return;
                }
                doConnect();
            });
        }

        /** 命令行直连入口：填好参数并立即连接。 */
        void autoConnect(String host, String port, String pin, String relayDevice) {
            hostField.setText(host);
            portField.setText(port);
            pinField.setText(pin);
            boolean relay = relayDevice != null && relayDevice.length() > 0;
            if (relay) {
                mode.setSelected(1);
                deviceField.setText(relayDevice);
            }
            SwingUtilities.invokeLater(this::doConnect);
        }

        private void doConnect() {
            String host = hostField.getText().trim();
            int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (Exception e) {
                status.setText("端口不是数字");
                status.setForeground(Theme.DANGER);
                return;
            }
            String pin = pinField.getText().trim();
            boolean relay = mode.selected() == 1;
            String device = deviceField.getText().trim();
            if (relay && device.isEmpty()) {
                status.setText("中继模式需要设备码");
                status.setForeground(Theme.DANGER);
                return;
            }
            status.setText("连接中…");
            status.setForeground(Theme.WARN);
            log("连接 " + host + ":" + port + (relay ? "（中继）" : "（局域网）"));
            session.connect(host, port, pin, relay, device, tlsCheck.isChecked());
        }

        void onConnected(String dev, int w, int h) {
            status.setText("已连接 " + dev);
            status.setForeground(Theme.OK);
            connectBtn.setText("断开连接");
        }

        void onClosed(String reason) {
            status.setText("已断开" + (reason == null ? "" : "：" + reason));
            status.setForeground(Theme.WARN);
            connectBtn.setText("连接");
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }
    }

    /* ============================================================ */
    /*                        最近连接页                             */
    /* ============================================================ */

    static final class RecentView extends JPanel {
        private final Session session;
        private final JPanel list = new JPanel();
        private final JTextArea logArea = new JTextArea();

        RecentView(final Session session) {
            this.session = session;
            setLayout(new BorderLayout(0, 12));
            setBackground(Theme.BG);
            setBorder(new EmptyBorder(22, 24, 16, 24));

            JPanel head = new JPanel(new BorderLayout());
            head.setOpaque(false);
            JPanel hleft = new JPanel();
            hleft.setOpaque(false);
            hleft.setLayout(new javax.swing.BoxLayout(hleft, javax.swing.BoxLayout.Y_AXIS));
            hleft.add(lbl("最近连接", 24f, Theme.TEXT, true));
            hleft.add(gap(4));
            hleft.add(lbl("点击回填参数 · 右键删除单条", 12f, Theme.TEXT_DIM, false));
            head.add(hleft, BorderLayout.WEST);
            PillButton clear = new PillButton("清空历史", PillButton.Kind.GHOST);
            clear.setPreferredSize(new Dimension(100, 32));
            clear.onClick(() -> {
                session.clearRecent();
                refresh();
            });
            head.add(pillBar(clear), BorderLayout.EAST);
            add(head, BorderLayout.NORTH);

            JPanel body = new JPanel(new BorderLayout(12, 0));
            body.setOpaque(false);

            Card card = new Card();
            card.setLayout(new BorderLayout());
            list.setOpaque(false);
            list.setLayout(new javax.swing.BoxLayout(list, javax.swing.BoxLayout.Y_AXIS));
            JScrollPane sp = new JScrollPane(list);
            sp.setOpaque(false);
            sp.getViewport().setOpaque(false);
            sp.setBorder(null);
            sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            card.add(sp, BorderLayout.CENTER);
            body.add(card, BorderLayout.CENTER);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(lbl("运行日志", 12.5f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(11f));
            logArea.setForeground(Theme.TEXT_DIM);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            logCard.add(ls, BorderLayout.CENTER);
            logCard.setPreferredSize(new Dimension(320, 0));
            body.add(logCard, BorderLayout.EAST);

            add(body, BorderLayout.CENTER);
            refresh();
        }

        void refresh() {
            SwingUtilities.invokeLater(() -> {
                list.removeAll();
                List<Session.Entry> all = new ArrayList<>(session.recent());
                if (all.isEmpty()) {
                    list.add(lbl("还没有记录 · 连过一次就会出现在这里", 12f, Theme.TEXT_FAINT, false));
                }
                for (final Session.Entry e : all) {
                    JPanel row = new ListRow();
                    row.setBorder(new EmptyBorder(8, 0, 8, 0));
                    JPanel col = new JPanel();
                    col.setOpaque(false);
                    col.setLayout(new javax.swing.BoxLayout(col, javax.swing.BoxLayout.Y_AXIS));
                    String title = e.relay ? ("设备码 " + (e.deviceCode == null ? "••••" : e.deviceCode))
                            : e.host;
                    col.add(lbl(title, 13f, Theme.TEXT, true));
                    col.add(lbl((e.relay ? "公网中继 · " : "局域网 · ") + ago(e.at),
                            11.5f, Theme.TEXT_FAINT, false));
                    row.add(col, BorderLayout.CENTER);
                    PillButton del = new PillButton("删除", PillButton.Kind.GHOST);
                    del.setPreferredSize(new Dimension(64, 28));
                    del.onClick(() -> {
                        session.recent().remove(e);
                        refresh();
                    });
                    row.add(pillBar(del), BorderLayout.EAST);
                    list.add(row);
                }
                list.revalidate();
                list.repaint();
            });
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }

        private static String ago(long at) {
            long d = System.currentTimeMillis() - at;
            if (d < 60000) return "刚刚";
            if (d < 3600000) return (d / 60000) + " 分钟前";
            if (d < 86400000) return (d / 3600000) + " 小时前";
            return (d / 86400000) + " 天前";
        }
    }

    /* ============================================================ */
    /*                        会话页                                 */
    /* ============================================================ */

    static final class SessionView extends JPanel {
        private final Session session;
        private final JLabel title = new JLabel("未连接");
        private final JLabel info = new JLabel("");
        private final VideoPanel video = new VideoPanel();
        private final JLabel stats = new JLabel("");
        private final JTextArea logArea = new JTextArea();
        private final Segmented codecSeg = new Segmented(new String[]{"H.264", "H.265"}, 0);
        private final Check audioCheck = new Check("转发被控端声音（需 root）", false);

        SessionView(final Session session) {
            this.session = session;
            setLayout(new BorderLayout(0, 10));
            setBackground(Theme.BG);
            setBorder(new EmptyBorder(14, 18, 14, 18));

            Card top = new Card();
            top.setLayout(new BorderLayout());
            JPanel left = row();
            left.add(lbl("VANTA", 13f, Theme.ACCENT, true));
            left.add(hgap(14));
            title.setFont(Theme.fontMedium(13f));
            title.setForeground(Theme.TEXT);
            left.add(title);
            left.add(hgap(12));
            info.setFont(Theme.font(11.5f));
            info.setForeground(Theme.TEXT_DIM);
            left.add(info);
            left.add(hgap(10));
            stats.setFont(Theme.font(11f));
            stats.setForeground(Theme.TEXT_FAINT);
            left.add(stats);
            top.add(left, BorderLayout.WEST);
            PillButton dis = new PillButton("断开连接", PillButton.Kind.DANGER);
            dis.onClick(() -> session.disconnect("手动断开"));
            top.add(pillBar(dis), BorderLayout.EAST);
            add(top, BorderLayout.NORTH);

            JPanel tools = new JPanel();
            tools.setOpaque(false);
            tools.setLayout(new javax.swing.BoxLayout(tools, javax.swing.BoxLayout.Y_AXIS));
            tools.add(tool("返回", () -> session.key(4)));
            tools.add(tool("主页", () -> session.key(3)));
            tools.add(tool("多任务", () -> session.key(187)));
            tools.add(tool("旋转", () -> log("旋转：被控端暂不支持远程旋转")));
            tools.add(tool("剪贴板", this::openClipboard));
            tools.add(tool("文件", () -> session.listFiles("")));
            tools.add(tool("声音", () -> {
                audioCheck.setChecked(!audioCheck.isChecked());
                session.audio(audioCheck.isChecked());
            }));
            add(tools, BorderLayout.WEST);

            JPanel center = new JPanel(new BorderLayout());
            center.setOpaque(false);
            center.add(video, BorderLayout.CENTER);
            add(center, BorderLayout.CENTER);

            JPanel right = new JPanel();
            right.setOpaque(false);
            right.setLayout(new javax.swing.BoxLayout(right, javax.swing.BoxLayout.Y_AXIS));
            right.setPreferredSize(new Dimension(290, 0));

            Card q = new Card();
            q.setLayout(new javax.swing.BoxLayout(q, javax.swing.BoxLayout.Y_AXIS));
            q.add(lbl("画质 / 码率", 13f, Theme.TEXT, true));
            JPanel qualityBox = new JPanel(new java.awt.GridLayout(2, 3, 6, 6));
            qualityBox.setOpaque(false);
            String[][] presets = {
                    {"极省流", "2000000", "3"},
                    {"省流", "3000000", "2"},
                    {"标准", "4000000", "1"},
                    {"流畅", "6000000", "1"},
                    {"高清", "8000000", "1"},
                    {"极高", "16000000", "1"}};
            for (String[] p : presets) {
                final int br = Integer.parseInt(p[1]);
                final int dv = Integer.parseInt(p[2]);
                PillButton b = new PillButton(p[0], PillButton.Kind.SECONDARY);
                b.setPreferredSize(new Dimension(80, 30));
                b.onClick(() -> session.quality(br, dv));
                qualityBox.add(b);
            }
            q.add(gap(10));
            q.add(qualityBox);
            q.add(gap(12));
            q.add(lbl("编码", 12f, Theme.TEXT_DIM, false));
            codecSeg.setPreferredSize(new Dimension(200, 34));
            codecSeg.onChange(() -> session.codec(codecSeg.selected() == 1 ? Proto.CODEC_HEVC : Proto.CODEC_AVC));
            q.add(gap(6));
            q.add(codecSeg);
            q.add(gap(8));
            q.add(lbl("更省带宽，需被控端 root；不支持时自动回退 H.264", 10.5f, Theme.TEXT_FAINT, false));
            q.add(gap(12));
            audioCheck.onChange(() -> session.audio(audioCheck.isChecked()));
            q.add(audioCheck);
            right.add(q);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(lbl("运行日志", 13f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(10.5f));
            logArea.setForeground(Theme.TEXT_DIM);
            logArea.setLineWrap(true);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            logCard.add(ls, BorderLayout.CENTER);
            right.add(logCard.grow());
            add(right, BorderLayout.EAST);

            video.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    video.requestFocusInWindow();
                    if (e.getButton() == MouseEvent.BUTTON3) {
                        session.key(4);
                        return;
                    }
                    if (e.getButton() == MouseEvent.BUTTON2) {
                        session.key(3);
                        return;
                    }
                    int[] p = video.toRemote(e.getX(), e.getY(), session.remoteW(), session.remoteH());
                    session.touch(p[0], p[1], true);
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON3 || e.getButton() == MouseEvent.BUTTON2) return;
                    session.touch(0, 0, false);
                }
            });
            video.addMouseMotionListener(new MouseAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    int[] p = video.toRemote(e.getX(), e.getY(), session.remoteW(), session.remoteH());
                    session.touch(p[0], p[1], true);
                }
            });
            video.addMouseWheelListener(e -> {
                int[] p = video.toRemote(e.getX(), e.getY(), session.remoteW(), session.remoteH());
                session.touch(p[0], p[1], true);
                session.touch(p[0], Math.max(0, p[1] - 120), true);
                session.touch(0, 0, false);
            });
            video.setFocusable(true);
            video.addKeyListener(new KeyAdapter() {
                @Override
                public void keyTyped(KeyEvent e) {
                    char c = e.getKeyChar();
                    if (c >= 32 && c < 127) session.text(String.valueOf(c));
                }

                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) session.key(4);
                }
            });
        }

        private JPanel tool(String label, Runnable r) {
            PillButton b = new PillButton(label, PillButton.Kind.SECONDARY);
            b.setPreferredSize(new Dimension(92, 32));
            b.onClick(r);
            JPanel w = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 4));
            w.setOpaque(false);
            w.add(b);
            return w;
        }

        void onConnected(String dev, int w, int h) {
            title.setText(dev);
            info.setText("● 已连接 · " + w + "x" + h);
            info.setForeground(Theme.OK);
            video.setHint("正在被控制");
            log("已连接 " + dev);
        }

        void onClosed(String reason) {
            info.setText("○ 已断开" + (reason == null ? "" : "：" + reason));
            info.setForeground(Theme.WARN);
            video.setImage(null);
            video.setHint("已断开，回到「连接」页重新连接");
            log("已断开" + (reason == null ? "" : "：" + reason));
        }

        void onJpeg(BufferedImage img) {
            SwingUtilities.invokeLater(() -> video.setImage(img));
        }

        void onStats(int fps, int kbps) {
            SwingUtilities.invokeLater(() -> stats.setText(fps + " fps · " + kbps + " kbps"));
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append("[" + now() + "] " + msg + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }

        private void openClipboard() {
            String text = JOptionPane.showInputDialog(this, "要写入被控端剪贴板的文字：");
            if (text != null) {
                session.clipSet(text);
                log("已写入被控端剪贴板 (" + text.length() + " 字)");
            }
        }
    }

    /* ============================================================ */
    /*                        文件页                                 */
    /* ============================================================ */

    static final class FilesView extends JPanel {
        private final Session session;
        private final JLabel pathLabel = new JLabel("/");
        private final JPanel list = new JPanel();
        private final JTextArea logArea = new JTextArea();
        private final JLabel pullStatus = new JLabel("");
        private String currentPath = "";
        private final RoundField clipField = new RoundField("", 20);

        FilesView(final Session session) {
            this.session = session;
            setLayout(new BorderLayout(0, 12));
            setBackground(Theme.BG);
            setBorder(new EmptyBorder(22, 24, 16, 24));

            JPanel head = new JPanel(new BorderLayout());
            head.setOpaque(false);
            JPanel hleft = new JPanel();
            hleft.setOpaque(false);
            hleft.setLayout(new javax.swing.BoxLayout(hleft, javax.swing.BoxLayout.Y_AXIS));
            hleft.add(lbl("文件", 24f, Theme.TEXT, true));
            hleft.add(gap(4));
            hleft.add(lbl("浏览被控端目录并下载到本机 · 目录不能直接下载", 12f, Theme.TEXT_DIM, false));
            head.add(hleft, BorderLayout.WEST);
            add(head, BorderLayout.NORTH);

            JPanel body = new JPanel(new BorderLayout(12, 0));
            body.setOpaque(false);

            Card browse = new Card();
            browse.setLayout(new BorderLayout());
            JPanel bh = row();
            PillButton up = new PillButton("‹ 返回上级", PillButton.Kind.GHOST);
            up.setPreferredSize(new Dimension(104, 30));
            up.onClick(() -> session.listFiles(parentOf(currentPath)));
            bh.add(up);
            bh.add(hgap(10));
            pathLabel.setFont(Theme.font(12.5f));
            pathLabel.setForeground(Theme.ACCENT);
            bh.add(pathLabel);
            browse.add(bh, BorderLayout.NORTH);
            list.setOpaque(false);
            list.setLayout(new javax.swing.BoxLayout(list, javax.swing.BoxLayout.Y_AXIS));
            JScrollPane sp = new JScrollPane(list);
            sp.setOpaque(false);
            sp.getViewport().setOpaque(false);
            sp.setBorder(new EmptyBorder(8, 0, 0, 0));
            sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            browse.add(sp, BorderLayout.CENTER);
            body.add(browse, BorderLayout.CENTER);

            JPanel side = new JPanel();
            side.setOpaque(false);
            side.setLayout(new javax.swing.BoxLayout(side, javax.swing.BoxLayout.Y_AXIS));
            side.setPreferredSize(new Dimension(320, 0));

            Card push = new Card();
            push.setLayout(new javax.swing.BoxLayout(push, javax.swing.BoxLayout.Y_AXIS));
            push.add(lbl("发送到被控端", 13f, Theme.TEXT, true));
            push.add(gap(8));
            JPanel drop = new JPanel();
            drop.setOpaque(false);
            drop.setPreferredSize(new Dimension(280, 104));
            drop.setLayout(new BorderLayout());
            JLabel dl = new JLabel("拖放文件到此处，发送到被控端", JLabel.CENTER);
            dl.setFont(Theme.font(12f));
            dl.setForeground(Theme.TEXT_DIM);
            drop.add(dl, BorderLayout.CENTER);
            drop.setTransferHandler(new javax.swing.TransferHandler() {
                @Override
                public boolean canImport(TransferSupport support) {
                    return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
                }

                @Override
                public boolean importData(TransferSupport support) {
                    try {
                        @SuppressWarnings("unchecked")
                        List<File> files = (List<File>) support.getTransferable()
                                .getTransferData(DataFlavor.javaFileListFlavor);
                        for (File f : files) session.pushFile(f);
                        return true;
                    } catch (Throwable ignored) {
                        return false;
                    }
                }
            });
            // 虚线框绘制
            drop.putClientProperty("dash", Boolean.TRUE);
            push.add(new DashWrap(drop));
            push.add(gap(10));
            PillButton sendFile = new PillButton("选择文件发送", PillButton.Kind.SECONDARY);
            sendFile.onClick(() -> {
                JFileChooser fc = new JFileChooser();
                if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
                    session.pushFile(fc.getSelectedFile());
                }
            });
            push.add(sendFile);
            push.add(gap(8));
            pullStatus.setFont(Theme.font(11.5f));
            pullStatus.setForeground(Theme.TEXT_FAINT);
            pullStatus.setText("未连接");
            push.add(pullStatus);
            side.add(push);

            Card clip = new Card();
            clip.setLayout(new javax.swing.BoxLayout(clip, javax.swing.BoxLayout.Y_AXIS));
            clip.add(lbl("剪贴板", 13f, Theme.TEXT, true));
            clip.add(gap(8));
            clip.add(lbl("要写入被控端的文字", 11.5f, Theme.TEXT_DIM, false));
            clip.add(gap(6));
            clip.add(clipField);
            clip.add(gap(8));
            JPanel cbtn = row();
            PillButton writePaste = new PillButton("写入并粘贴", PillButton.Kind.SECONDARY);
            writePaste.setPreferredSize(new Dimension(110, 30));
            writePaste.onClick(() -> {
                String t = clipField.getText();
                session.clipSet(t);
                session.text(t);
                log("已写入并请求粘贴 (" + t.length() + " 字)");
            });
            PillButton writeOnly = new PillButton("仅写剪贴板", PillButton.Kind.GHOST);
            writeOnly.setPreferredSize(new Dimension(100, 30));
            writeOnly.onClick(() -> {
                session.clipSet(clipField.getText());
                log("已写入被控端剪贴板");
            });
            cbtn.add(writePaste);
            cbtn.add(hgap(8));
            cbtn.add(writeOnly);
            clip.add(cbtn);
            clip.add(gap(8));
            PillButton readClip = new PillButton("读取被控端剪贴板", PillButton.Kind.GHOST);
            readClip.setPreferredSize(new Dimension(150, 30));
            readClip.onClick(() -> {
                session.clipGet();
                log("已请求读取被控端剪贴板");
            });
            clip.add(readClip);
            side.add(clip);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(lbl("运行日志", 12.5f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(10.5f));
            logArea.setForeground(Theme.TEXT_DIM);
            logArea.setLineWrap(true);
            JScrollPane lsp = new JScrollPane(logArea);
            lsp.setOpaque(false);
            lsp.getViewport().setOpaque(false);
            lsp.setBorder(new EmptyBorder(6, 0, 0, 0));
            logCard.add(lsp, BorderLayout.CENTER);
            side.add(logCard.grow());

            body.add(side, BorderLayout.EAST);
            add(body, BorderLayout.CENTER);
        }

        void refresh() {
            session.listFiles(currentPath);
        }

        void onFileList(final String path, final List<String[]> rows) {
            SwingUtilities.invokeLater(() -> {
                currentPath = path == null ? "" : path;
                pathLabel.setText(currentPath.isEmpty() ? "/" : currentPath);
                list.removeAll();
                if (rows.isEmpty()) {
                    list.add(lbl("（目录为空或没有权限）", 12f, Theme.TEXT_FAINT, false));
                }
                for (final String[] rowData : rows) {
                    final String name = rowData[0];
                    final long size = Long.parseLong(rowData[1]);
                    final boolean dir = "1".equals(rowData[2]);
                    JPanel row = new ListRow();
                    row.setBorder(new EmptyBorder(6, 0, 6, 0));
                    JPanel col = new JPanel();
                    col.setOpaque(false);
                    col.setLayout(new javax.swing.BoxLayout(col, javax.swing.BoxLayout.Y_AXIS));
                    col.add(lbl((dir ? "📁 " : "📄 ") + name, 12.5f, Theme.TEXT, !dir));
                    col.add(lbl(dir ? "目录" : human(size), 11f, Theme.TEXT_FAINT, false));
                    row.add(col, BorderLayout.CENTER);
                    if (dir) {
                        PillButton open = new PillButton("打开", PillButton.Kind.GHOST);
                        open.setPreferredSize(new Dimension(64, 28));
                        open.onClick(() -> session.listFiles(join(currentPath, name)));
                        row.add(pillBar(open), BorderLayout.EAST);
                    } else {
                        PillButton dl = new PillButton("下载", PillButton.Kind.SECONDARY);
                        dl.setPreferredSize(new Dimension(64, 28));
                        dl.onClick(() -> {
                            session.pullFile(join(currentPath, name));
                            log("开始下载 " + name);
                        });
                        row.add(pillBar(dl), BorderLayout.EAST);
                    }
                    list.add(row);
                }
                list.revalidate();
                list.repaint();
            });
        }

        void onPullBegin(final String name, final long size) {
            SwingUtilities.invokeLater(() -> pullStatus.setText("正在接收 " + name + " …"));
        }

        void onPullEnd() {
            SwingUtilities.invokeLater(() -> pullStatus.setText("已保存到 ~/Downloads/VANTA"));
            log("下载完成，已保存到 ~/Downloads/VANTA");
        }

        void onPullError(final String msg) {
            SwingUtilities.invokeLater(() -> pullStatus.setText("下载失败：" + msg));
        }

        void onClipRead(String text) {
            SwingUtilities.invokeLater(() -> {
                clipField.setText(text);
                log("已读取被控端剪贴板（" + text.length() + " 字）");
            });
        }

        void onClosed() {
            SwingUtilities.invokeLater(() -> {
                list.removeAll();
                pathLabel.setText("/");
                pullStatus.setText("未连接");
            });
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }

        private static String join(String base, String name) {
            if (base == null || base.isEmpty()) return name;
            return base.endsWith("/") ? base + name : base + "/" + name;
        }

        private static String parentOf(String path) {
            if (path == null || path.isEmpty()) return "";
            int i = path.lastIndexOf('/');
            return i <= 0 ? "" : path.substring(0, i);
        }

        private static String human(long size) {
            if (size < 1024) return size + " B";
            if (size < 1024 * 1024) return (size / 1024) + " KB";
            if (size < 1024L * 1024 * 1024) return (size / 1024 / 1024) + " MB";
            return (size / 1024 / 1024 / 1024) + " GB";
        }
    }

    /** 给拖放区画虚线边框的小包装。 */
    static final class DashWrap extends JPanel {
        private final JPanel inner;

        DashWrap(JPanel inner) {
            this.inner = inner;
            setOpaque(false);
            setLayout(new BorderLayout());
            add(inner, BorderLayout.CENTER);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            Theme.fill(g2, new Color(0x14181F), 0, 0, getWidth(), getHeight(), 12);
            g2.setColor(Theme.STROKE);
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                    0, new float[]{6, 4}, 0));
            g2.drawRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 12, 12);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /* ============================================================ */
    /*                        设置页                                 */
    /* ============================================================ */

    static final class SettingsView extends JPanel {
        private final RoundField portField = new RoundField("9200", 6);
        private final JLabel hostState = new JLabel("未启动");
        private final JLabel pinLabel = new JLabel("------");
        private final PillButton startBtn = new PillButton("开始监听", PillButton.Kind.PRIMARY);
        private final JTextArea logArea = new JTextArea();

        SettingsView(final Session session) {
            setLayout(new BorderLayout(0, 12));
            setBackground(Theme.BG);
            setBorder(new EmptyBorder(22, 24, 16, 24));

            JPanel head = new JPanel();
            head.setOpaque(false);
            head.setLayout(new javax.swing.BoxLayout(head, javax.swing.BoxLayout.Y_AXIS));
            head.add(lbl("设置", 24f, Theme.TEXT, true));
            head.add(gap(4));
            head.add(lbl("被手机控制 · 本机作为被控端", 12f, Theme.TEXT_DIM, false));
            add(head, BorderLayout.NORTH);

            JPanel body = new JPanel(new BorderLayout(12, 0));
            body.setOpaque(false);

            Card host = new Card();
            host.setLayout(new javax.swing.BoxLayout(host, javax.swing.BoxLayout.Y_AXIS));
            host.add(lbl("本机作为被控端", 13f, Theme.TEXT, true));
            host.add(gap(6));
            host.add(lbl("手机控制端连过来即可看到这台电脑的画面并操作鼠标键盘", 11.5f, Theme.TEXT_DIM, false));
            host.add(gap(12));
            JPanel prow = row();
            prow.add(lbl("监听端口", 12f, Theme.TEXT_DIM, false));
            prow.add(hgap(8));
            prow.add(portField);
            host.add(prow);
            host.add(gap(10));
            JPanel pinRow = row();
            pinRow.add(lbl("PIN", 12f, Theme.TEXT_DIM, false));
            pinRow.add(hgap(10));
            pinLabel.setFont(Theme.fontMedium(26f));
            pinLabel.setForeground(Theme.ACCENT);
            pinRow.add(pinLabel);
            host.add(pinRow);
            host.add(gap(12));
            host.add(startBtn);
            host.add(gap(8));
            hostState.setFont(Theme.font(12f));
            hostState.setForeground(Theme.WARN);
            host.add(hostState);
            host.add(gap(10));
            host.add(lbl("提示：手机控制端在「连接」页填本机 IP、端口与上面的 PIN。", 11f, Theme.TEXT_FAINT, false));
            body.add(host, BorderLayout.CENTER);

            Card decode = new Card();
            decode.setLayout(new javax.swing.BoxLayout(decode, javax.swing.BoxLayout.Y_AXIS));
            decode.add(lbl("画面解码", 13f, Theme.TEXT, true));
            decode.add(gap(6));
            decode.add(lbl("有 ffmpeg 时用 H.264/H.265（带宽低、帧率高）；没有就 JPEG 直传。改完下次连接生效。",
                    11.5f, Theme.TEXT_DIM, false));
            decode.add(gap(10));
            final Segmented decoderSeg = new Segmented(new String[]{"自动", "ffmpeg", "JPEG"}, 
                    "jpeg".equals(session.decodeMode()) ? 2 : ("ffmpeg".equals(session.decodeMode()) ? 1 : 0));
            decoderSeg.setPreferredSize(new Dimension(220, 34));
            decoderSeg.onChange(() -> session.setDecodeMode(
                    decoderSeg.selected() == 2 ? "jpeg" : (decoderSeg.selected() == 1 ? "ffmpeg" : "auto")));
            decode.add(decoderSeg);
            decode.add(gap(10));
            final JLabel ffPath = lbl(session.ffmpegPath() == null
                    ? "未找到 ffmpeg（可放到程序目录或加入 PATH）"
                    : "ffmpeg: " + session.ffmpegPath(), 11f,
                    session.ffmpegPath() == null ? Theme.WARN : Theme.TEXT_FAINT, false);
            decode.add(ffPath);
            decode.add(gap(8));
            PillButton rescan = new PillButton("重新查找 ffmpeg", PillButton.Kind.GHOST);
            rescan.setPreferredSize(new Dimension(150, 30));
            rescan.onClick(() -> {
                session.rescanFfmpeg();
                ffPath.setText(session.ffmpegPath() == null
                        ? "未找到 ffmpeg（可放到程序目录或加入 PATH）"
                        : "ffmpeg: " + session.ffmpegPath());
                ffPath.setForeground(session.ffmpegPath() == null ? Theme.WARN : Theme.TEXT_FAINT);
            });
            decode.add(rescan);

            JPanel rightCol = new JPanel();
            rightCol.setOpaque(false);
            rightCol.setLayout(new javax.swing.BoxLayout(rightCol, javax.swing.BoxLayout.Y_AXIS));
            rightCol.setPreferredSize(new Dimension(380, 0));
            rightCol.add(decode);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(lbl("运行日志", 12.5f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(11f));
            logArea.setForeground(Theme.TEXT_DIM);
            logArea.setLineWrap(true);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            logCard.add(ls, BorderLayout.CENTER);
            rightCol.add(logCard.grow());
            body.add(rightCol, BorderLayout.EAST);

            add(body, BorderLayout.CENTER);

            startBtn.onClick(() -> {
                if (session.hostRunning()) {
                    session.stopHost();
                    startBtn.setText("开始监听");
                    hostState.setText("已停止");
                    hostState.setForeground(Theme.WARN);
                    pinLabel.setText("------");
                } else {
                    int port;
                    try {
                        port = Integer.parseInt(portField.getText().trim());
                    } catch (Exception e) {
                        hostState.setText("端口不是数字");
                        hostState.setForeground(Theme.DANGER);
                        return;
                    }
                    session.startHost(port);
                    startBtn.setText("停止监听");
                    hostState.setText("监听中 · 端口 " + port);
                    hostState.setForeground(Theme.OK);
                    pinLabel.setText(session.hostPin());
                }
            });

            session.setHostState(msg -> SwingUtilities.invokeLater(() -> {
                hostState.setText(msg);
                hostState.setForeground(msg.startsWith("正在被控制") ? Theme.ACCENT : Theme.OK);
                if (session.hostPin() != null && !session.hostPin().isEmpty()) {
                    pinLabel.setText(session.hostPin());
                }
            }));
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }
    }

    /* ============================================================ */
    /*                        小工具                                 */
    /* ============================================================ */

    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss");

    static String now() {
        return TIME.format(new Date());
    }

    static byte[] toJpeg(BufferedImage img, float quality) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(256 * 1024);
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(quality);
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

    static JLabel lbl(String text, float size, Color color, boolean medium) {
        JLabel l = new JLabel(text);
        l.setFont(medium ? Theme.fontMedium(size) : Theme.font(size));
        l.setForeground(color);
        return l;
    }

    /** 一行（FlowLayout）：高度恒等于内容高度，纵向 BoxLayout 里不被拉长。 */
    static final class FlowRow extends JPanel {
        FlowRow(int align) {
            super(new java.awt.FlowLayout(align, 0, 0));
            setOpaque(false);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }
    }

    /** 列表里的一行：高度恒等于内容高度，不被列表容器拉伸。 */
    static final class ListRow extends JPanel {
        ListRow() {
            super(new BorderLayout());
            setOpaque(false);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }
    }

    /** 纵向排列且高度固定的容器（表单块等）。 */
    static final class FixedBox extends JPanel {
        FixedBox() {
            setOpaque(false);
            setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }
    }

    static JPanel row() {
        return new FlowRow(java.awt.FlowLayout.LEFT);
    }

    /** 放在 BorderLayout.EAST/WEST 的按钮条：按钮保持原尺寸并竖直居中。 */
    static JPanel pillBar(java.awt.Component... items) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS));
        p.add(javax.swing.Box.createVerticalGlue());
        JPanel r = row();
        for (java.awt.Component c : items) r.add(c);
        p.add(r);
        p.add(javax.swing.Box.createVerticalGlue());
        return p;
    }

    static JComponent gap(int h) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setPreferredSize(new Dimension(1, h));
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, h));
        return p;
    }

    static JComponent hgap(int w) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setPreferredSize(new Dimension(w, 1));
        p.setMaximumSize(new Dimension(w, 1));
        return p;
    }

    static JPanel field(String label, JComponent input, int width) {
        JPanel p = new FixedBox();
        p.add(lbl(label, 11.5f, Theme.TEXT_DIM, false));
        p.add(gap(5));
        input.setPreferredSize(new Dimension(width, 36));
        p.add(input);
        return p;
    }
}
