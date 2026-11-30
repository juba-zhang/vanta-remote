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
 * 界面按网易 UU 远程的桌面端风格实现：浅色底（#F0F5F8 / #FFFFFF / #F8FBFD）、
 * 蓝色主色（#3384FF）、自绘标题栏 + 左侧分组导航（我的设备 / 远程协助 / 收藏设备 / 设置）。
 *
 * 功能仍是 VANTA 自己的协议：局域网直连或公网中继，握手后由被控端推流
 * （ffmpeg 解 H.264/H.265，没有 ffmpeg 就回退 JPEG 直传）。
 */
public final class VantaPc extends JFrame {

    static final String VERSION = "2.5";

    private final UuUi.UuShell shell;

    public VantaPc() {
        super("VANTA 远程桌面");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setUndecorated(true);
        setBackground(UuUi.T.BG);

        shell = new UuUi.UuShell(this);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UuUi.T.BG);
        root.add(new UuUi.TitleBar(this), BorderLayout.NORTH);
        root.add(shell, BorderLayout.CENTER);
        setContentPane(root);
        setSize(1000, 700);
        setMinimumSize(new Dimension(940, 640));
        setLocationRelativeTo(null);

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
            if (System.getProperty("vanta.debug") != null) {
                System.out.println("[dbg] debug on");
                System.out.flush();
            }
            VantaPc app = new VantaPc();
            app.setVisible(true);
            String check = System.getenv("VANTA_UI_CHECK");
            if (check != null && !check.isEmpty()) {
                UuUi.selfCheck(app.shell, Integer.parseInt(check.trim()));
            }
            if (args.length >= 3) {
                app.shell.autoConnect(args[0], args[1], args[2], args.length >= 4 ? args[3] : null);
            }
        });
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
        private final java.util.concurrent.atomic.AtomicLong frames =
                new java.util.concurrent.atomic.AtomicLong();
        private final java.util.concurrent.atomic.AtomicLong feeds =
                new java.util.concurrent.atomic.AtomicLong();
        private final java.util.concurrent.atomic.AtomicLong fedBytes =
                new java.util.concurrent.atomic.AtomicLong();
        private final java.util.concurrent.atomic.AtomicLong outBytes =
                new java.util.concurrent.atomic.AtomicLong();
        private static final boolean DBG = System.getenv("VANTA_DEBUG") != null
                || System.getProperty("vanta.debug") != null;

        private static void dbg(String msg) {
            if (DBG) {
                System.out.println("[ffmpeg] " + msg);
                System.out.flush();
            }
        }

        FfmpegDecoder(String ffmpegPath, Sink sink) {
            this.ffmpegPath = ffmpegPath;
            this.sink = sink;
        }

        private volatile int major;
        private boolean majorParsed;

        /** ffmpeg 主版本号；-fps_mode 需要 5.1+，老版本就不加这个参数。 */
        private int major() {
            if (!majorParsed) {
                majorParsed = true;
                major = 99;
                try {
                    Process p = new ProcessBuilder(ffmpegPath, "-version").redirectErrorStream(true).start();
                    try (java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(p.getInputStream()))) {
                        String line = r.readLine();
                        if (line != null) {
                            java.util.regex.Matcher m = java.util.regex.Pattern
                                    .compile("version\\s+(\\d+)").matcher(line);
                            if (m.find()) {
                                major = Integer.parseInt(m.group(1));
                            }
                        }
                    }
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return major;
        }

        boolean start() {
            stop();
            try {
                java.util.List<String> cmd = new java.util.ArrayList<>();
                cmd.add(ffmpegPath);
                cmd.add("-hide_banner");
                cmd.add("-loglevel");
                cmd.add("error");
                // 注意：不要加 -fflags nobuffer / -flags low_delay，实测会让 ffmpeg 一帧都不输出
                // （只有首个关键帧之后彻底停住，画面就"定格在第一帧"）。
                // 低延迟改用下面这组：probesize/analyzeduration 压到最小 + passthrough 不补帧。
                cmd.add("-probesize");
                cmd.add("32");
                cmd.add("-analyzeduration");
                cmd.add("0");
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
                cmd.add("-pix_fmt");
                cmd.add("yuvj420p");
                if (major() >= 5) {
                    cmd.add("-fps_mode");
                    cmd.add("passthrough");
                }
                cmd.add("pipe:1");
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(false);
                proc = pb.start();
                stdin = proc.getOutputStream();
                running = true;
                startReader(proc.getInputStream());
                startErrReader(proc.getErrorStream());
                sink.onLog("ffmpeg 解码已启动（" + ffmpegPath + "）");
                dbg("start codec=" + codec + " major=" + major() + " path=" + ffmpegPath);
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
                long k = feeds.incrementAndGet();
                long total = fedBytes.addAndGet(data.length);
                if (k <= 12 || k % 90 == 0) {
                    dbg("送入 ffmpeg #" + k + " " + data.length + "B，累计 " + total + "B");
                }
            } catch (Throwable t) {
                dbg("feed 失败 → 停止解码: " + t);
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
                        long total = outBytes.addAndGet(n);
                        if (total % (256 * 1024) < n) {
                            dbg("ffmpeg 输出累计 " + total + " 字节，已解 " + frames.get() + " 帧");
                        }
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
                                                long done = frames.incrementAndGet();
                                                if (done <= 5 || done % 30 == 0) {
                                                    dbg("解出帧 #" + done + " " + jpeg.length + "B");
                                                }
                                            } catch (Throwable t) {
                                                dbg("jpeg 解码失败: " + t);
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
                } catch (Throwable t) {
                    dbg("读线程异常退出: " + t);
                }
                dbg("读线程结束：running=" + running + " 已解 " + frames.get() + " 帧，输出 "
                        + outBytes.get() + "B");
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
                        if (line.trim().length() > 0) {
                            dbg("stderr: " + line.trim());
                            if (sink != null) sink.onLog("ffmpeg: " + line.trim());
                        }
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
        // 免 jpackage 运行（jar + 自带 JRE 的 Win7 包）时，从 jar 所在目录找
        try {
            java.io.File jar = new java.io.File(VantaPc.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            java.io.File dir = jar.isDirectory() ? jar : jar.getParentFile();
            if (dir != null) candidates.add(new File(dir, exe).getAbsolutePath());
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
            int port;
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

        void rememberLan(String host, int port, String pin) {
            Entry e = new Entry();
            e.host = host;
            e.pin = pin;
            e.port = port;
            e.relay = false;
            e.at = System.currentTimeMillis();
            addRecent(e);
        }

        void rememberRelay(String host, int port, String deviceCode, String pin) {
            Entry e = new Entry();
            e.host = host;
            e.port = port;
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
                    if (relay) rememberRelay(host, port, deviceCode, pin);
                    else rememberLan(host, port, pin);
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
                    startKeepAlive(l);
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

        /**
         * 心跳保活：被控端要求控制端 30 秒内必须有消息，否则判定"控制端无响应"并停止采集，
         * 控制端画面就卡在最后一帧。空闲时每 8 秒发一次 PING（被控端回 PONG）。
         */
        private void startKeepAlive(final Link l) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (connected && link == l) {
                        try {
                            Thread.sleep(8000);
                        } catch (InterruptedException e) {
                            return;
                        }
                        if (!connected || link != l) {
                            return;
                        }
                        try {
                            l.send(Proto.T_PING, new byte[0]);
                        } catch (Throwable e) {
                            return;
                        }
                    }
                }
            }, "vanta-keepalive");
            t.setDaemon(true);
            t.start();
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
    /** 把画面编码成 JPEG 字节（被控端推流用）。 */
    static byte[] toJpeg(BufferedImage img, float quality) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(bo)) {
                writer.setOutput(ios);
                ImageWriteParam p = writer.getDefaultWriteParam();
                if (p.canWriteCompressed()) {
                    p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    p.setCompressionQuality(Math.max(0.1f, Math.min(1f, quality)));
                }
                writer.write(null, new IIOImage(img, null, null), p);
            } finally {
                writer.dispose();
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }
}
