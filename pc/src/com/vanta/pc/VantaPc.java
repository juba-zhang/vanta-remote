package com.vanta.pc;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * VANTA PC 客户端（纯 Java，无第三方依赖）。
 *
 * 两个角色：
 *   ① 控制手机：连到安卓被控端（局域网 IP+端口，或公网中继设备码+PIN），看画面、鼠标点按拖拽、键盘输入。
 *   ② 被手机控制：在本机起一个监听，安卓控制端连进来后看电脑画面并操作鼠标键盘。
 *
 * 画面为什么用 JPEG：安卓侧的编码流是 H.264/H.265，纯 Java 没有可靠解码器，
 * 所以两端约定「JPEG 帧模式」（T_VIDEO_FMT / T_JPEG_FRAME），用 ImageIO 直接画。
 * 局域网里 1600x900、质量 60 的 JPEG 一帧约 100–200 KB，够用。
 */
public final class VantaPc extends JFrame {

    private static final String VERSION = "1.0";
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss");

    private final ControllerTab controllerTab = new ControllerTab();
    private final HostTab hostTab = new HostTab();

    public VantaPc() {
        super("VANTA PC " + VERSION + " · 安卓远程控制");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1040, 720);
        setLocationRelativeTo(null);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("控制手机", controllerTab);
        tabs.addTab("被手机控制", hostTab);
        setContentPane(tabs);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                controllerTab.shutdown();
                hostTab.shutdown();
            }
        });
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new VantaPc().setVisible(true));
    }

    /* ============================================================ */
    /*                        共用小工具                              */
    /* ============================================================ */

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

    static BufferedImage decodeJpeg(byte[] data) {
        try {
            return ImageIO.read(new ByteArrayInputStream(data));
        } catch (Throwable t) {
            return null;
        }
    }

    /* ============================================================ */
    /*                      ① 控制手机                               */
    /* ============================================================ */

    final class ControllerTab extends JPanel {
        private final JTextField hostField = new JTextField("192.168.1.23");
        private final JTextField portField = new JTextField("8899");
        private final JTextField deviceField = new JTextField("");
        private final JPasswordField pinField = new JPasswordField();
        private final JCheckBox relayBox = new JCheckBox("走公网中继");
        private final JCheckBox tlsBox = new JCheckBox("TLS", true);
        private final JButton connectBtn = new JButton("连接");
        private final VideoPanel video = new VideoPanel();
        private final JLabel status = new JLabel("未连接");
        private final JTextArea logArea = new JTextArea(5, 80);

        private volatile Link link;
        private volatile boolean running;
        private volatile int remoteW = 1600;
        private volatile int remoteH = 900;
        private Thread reader;
        private final ExecutorService decodeExec = Executors.newSingleThreadExecutor();

        ControllerTab() {
            setLayout(new BorderLayout());

            JPanel bar = new JPanel();
            bar.add(new JLabel("地址"));
            hostField.setColumns(14);
            bar.add(hostField);
            bar.add(new JLabel("端口"));
            portField.setColumns(5);
            bar.add(portField);
            bar.add(relayBox);
            bar.add(tlsBox);
            bar.add(new JLabel("设备码"));
            deviceField.setColumns(7);
            bar.add(deviceField);
            bar.add(new JLabel("PIN"));
            pinField.setColumns(6);
            bar.add(pinField);
            bar.add(connectBtn);
            add(bar, BorderLayout.NORTH);

            JPanel toolbar = new JPanel();
            toolbar.add(button("返回", () -> sendKey(4)));
            toolbar.add(button("主页", () -> sendKey(3)));
            toolbar.add(button("最近", () -> sendKey(187)));
            toolbar.add(button("输入文字", this::sendTextDialog));
            toolbar.add(button("剪贴板", this::readClipboard));
            toolbar.add(button("推文件", this::sendFileDialog));
            add(toolbar, BorderLayout.SOUTH);

            video.setBackground(new Color(0x0E1116));
            JScrollPane sp = new JScrollPane(video);
            sp.setBorder(BorderFactory.createEmptyBorder());
            add(sp, BorderLayout.CENTER);

            logArea.setEditable(false);
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.add(status, BorderLayout.NORTH);
            JScrollPane logSp = new JScrollPane(logArea);
            logSp.setPreferredSize(new Dimension(100, 90));
            bottom.add(logSp, BorderLayout.CENTER);
            add(bottom, BorderLayout.SOUTH);

            connectBtn.addActionListener(e -> {
                if (running) disconnect();
                else connect();
            });

            video.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    sendTouch(e, true);
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    sendTouch(e, false);
                }
            });
            video.addMouseMotionListener(new MouseAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    sendTouch(e, true);
                }
            });
            setFocusable(true);
            addKeyListener(new KeyAdapter() {
                @Override
                public void keyTyped(KeyEvent e) {
                    char c = e.getKeyChar();
                    if (c >= 32 && c < 127) sendText(String.valueOf(c));
                    if (c == '\b') sendKey(67);
                    if (c == '\n') sendKey(66);
                }

                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) sendKey(4);
                }
            });
        }

        private JButton button(String text, Runnable r) {
            JButton b = new JButton(text);
            b.addActionListener(e -> r.run());
            return b;
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append(now() + "  " + msg + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }

        void connect() {
            final String host = hostField.getText().trim();
            final int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (Exception ex) {
                log("端口不是数字");
                return;
            }
            final String pin = new String(pinField.getPassword());
            final boolean relay = relayBox.isSelected();
            final boolean tls = tlsBox.isSelected();
            final String device = deviceField.getText().trim();
            running = true;
            connectBtn.setText("断开");
            status.setText("连接中…");
            log("连接 " + host + ":" + port + (relay ? "（中继）" : "（局域网）"));

            new Thread(() -> {
                Socket s = null;
                try {
                    if (relay) {
                        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
                        s = o.socket;
                        RelayClient.pair(s, "ctrl", device, pin, "vanta-pc", 20000);
                    } else {
                        s = new Socket();
                        s.connect(new InetSocketAddress(host, port), 8000);
                    }
                    s.setTcpNoDelay(true);
                    Link l = new Link(s);
                    l.setTimeout(8000);
                    Link.W hello = new Link.W();
                    hello.i(Proto.VERSION).utf("VANTA PC").utf(pin);
                    l.send(Proto.T_HELLO, hello.toByteArray());
                    Link.Frame f = l.read();
                    if (f.type != Proto.T_HELLO_RESP) throw new IOException("握手响应异常: " + Proto.typeName(f.type));
                    Link.R r = new Link.R(f.data);
                    int st = r.i();
                    String devName = r.utf();
                    r.i();
                    remoteW = r.i();
                    remoteH = r.i();
                    r.i();
                    String msg = r.utf();
                    if (st != Proto.ST_OK) throw new IOException(Proto.statusName(st) + " " + msg);
                    l.setTimeout(0);
                    link = l;
                    log("已连接 " + devName + "（" + remoteW + "x" + remoteH + "）");
                    status.setText("已连接 " + devName);
                    // 请求 JPEG 画面（PC 端没有 H.264 解码器）
                    l.send(Proto.T_VIDEO_FMT, new Link.W().i(2).toByteArray());
                    readLoop(l);
                } catch (Throwable t) {
                    log("连接失败: " + t.getMessage());
                    status.setText("连接失败");
                    running = false;
                    SwingUtilities.invokeLater(() -> connectBtn.setText("连接"));
                    try {
                        if (s != null) s.close();
                    } catch (Throwable ignored) {
                    }
                }
            }, "vanta-pc-connect").start();
        }

        void disconnect() {
            running = false;
            Link l = link;
            link = null;
            if (l != null) {
                try {
                    l.send(Proto.T_BYE, new byte[0]);
                } catch (Throwable ignored) {
                }
                l.close();
            }
            connectBtn.setText("连接");
            status.setText("已断开");
            log("已断开");
        }

        private void readLoop(Link l) {
            try {
                while (running) {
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
                            decodeExec.execute(() -> {
                                BufferedImage img = decodeJpeg(jpeg);
                                if (img != null) SwingUtilities.invokeLater(() -> video.setImage(img));
                            });
                            break;
                        }
                        case Proto.T_VIDEO_CONFIG: {
                            log("对端只提供编码流画面（H.264/H.265），PC 端无法解码，请确认对端已切到 JPEG 模式");
                            l.send(Proto.T_VIDEO_FMT, new Link.W().i(2).toByteArray());
                            break;
                        }
                        case Proto.T_STATS: {
                            final int fps = r.i();
                            final int kbps = r.i();
                            SwingUtilities.invokeLater(() -> status.setText(
                                    "已连接 · " + remoteW + "x" + remoteH + " · " + fps + " fps · " + kbps + " kbps"));
                            break;
                        }
                        case Proto.T_LOG: {
                            log("对端: " + r.utf());
                            break;
                        }
                        case Proto.T_CLIP_DATA: {
                            String text = r.utf();
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(text), null);
                            log("已取到对端剪贴板（已复制到本机）");
                            break;
                        }
                        case Proto.T_BYE:
                            throw new IOException("对端结束了会话");
                        default:
                            break;
                    }
                }
            } catch (Throwable t) {
                if (running) log("连接中断: " + t.getMessage());
            } finally {
                running = false;
                SwingUtilities.invokeLater(() -> connectBtn.setText("连接"));
            }
        }

        /** 鼠标 → 触摸快照（坐标换算到被控端像素）。 */
        private void sendTouch(MouseEvent e, boolean down) {
            Link l = link;
            if (l == null || !running) return;
            int[] p = video.toRemote(e.getX(), e.getY(), remoteW, remoteH);
            Link.W w = new Link.W();
            if (!down) {
                w.i(0);
            } else {
                w.i(1).i(0).f(p[0]).f(p[1]);
            }
            try {
                l.send(Proto.T_TOUCH, w.toByteArray());
            } catch (IOException ex) {
                log("发送触摸失败: " + ex.getMessage());
            }
        }

        private void sendKey(int keyCode) {
            Link l = link;
            if (l == null) return;
            try {
                Link.W w = new Link.W();
                w.i(keyCode).i(0);
                l.send(Proto.T_KEY, w.toByteArray());
                Link.W w2 = new Link.W();
                w2.i(keyCode).i(1);
                l.send(Proto.T_KEY, w2.toByteArray());
                log("发送按键 " + keyCode);
            } catch (IOException e) {
                log("发送按键失败: " + e.getMessage());
            }
        }

        private void sendText(String text) {
            Link l = link;
            if (l == null) return;
            try {
                l.send(Proto.T_TEXT, new Link.W().utf(text).toByteArray());
            } catch (IOException e) {
                log("发送文字失败: " + e.getMessage());
            }
        }

        private void sendTextDialog() {
            String s = javax.swing.JOptionPane.showInputDialog(this, "要输入到手机的文字：");
            if (s != null && s.length() > 0) sendText(s);
        }

        private void readClipboard() {
            Link l = link;
            if (l == null) return;
            try {
                l.send(Proto.T_CLIP_GET, new byte[0]);
                log("已请求对端剪贴板");
            } catch (IOException e) {
                log("请求失败: " + e.getMessage());
            }
        }

        private void sendFileDialog() {
            Link l = link;
            if (l == null) return;
            javax.swing.JFileChooser fc = new javax.swing.JFileChooser();
            if (fc.showOpenDialog(this) != javax.swing.JFileChooser.APPROVE_OPTION) return;
            final File file = fc.getSelectedFile();
            if (file == null) return;
            new Thread(() -> {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(file);
                    Link.W w = new Link.W();
                    w.utf(file.getName()).l(file.length());
                    l.send(Proto.T_FILE_BEGIN, w.toByteArray());
                    byte[] buf = new byte[48 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        byte[] chunk = Arrays.copyOf(buf, n);
                        l.send(Proto.T_FILE_CHUNK, new Link.W().bytes(chunk).toByteArray());
                    }
                    in.close();
                    l.send(Proto.T_FILE_END, new byte[0]);
                    log("已推送 " + file.getName() + "（" + (file.length() / 1024) + " KB）");
                } catch (Throwable t) {
                    log("推送失败: " + t.getMessage());
                }
            }, "vanta-pc-push").start();
        }

        void shutdown() {
            disconnect();
        }
    }

    /* ============================================================ */
    /*                      ② 被手机控制                             */
    /* ============================================================ */

    final class HostTab extends JPanel {
        private final JTextField portField = new JTextField("9200");
        private final JLabel pinLabel = new JLabel("------");
        private final JButton startBtn = new JButton("开始监听");
        private final JLabel status = new JLabel("未启动");
        private final JTextArea logArea = new JTextArea(8, 80);
        private final JCheckBox allowControl = new JCheckBox("允许对端操作本机鼠标键盘", true);

        private volatile boolean running;
        private volatile String pin = "";
        private ServerSocket server;
        private volatile Link link;
        private Thread acceptThread;
        private Thread captureThread;
        private Robot robot;
        private volatile int clientVideoW = 1080;
        private volatile int clientVideoH = 1920;

        HostTab() {
            setLayout(new BorderLayout());
            JPanel bar = new JPanel();
            bar.add(new JLabel("监听端口"));
            portField.setColumns(6);
            bar.add(portField);
            bar.add(new JLabel("PIN"));
            pinLabel.setFont(pinLabel.getFont().deriveFont(22f));
            bar.add(pinLabel);
            bar.add(startBtn);
            bar.add(allowControl);
            add(bar, BorderLayout.NORTH);

            status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
            add(status, BorderLayout.SOUTH);

            logArea.setEditable(false);
            JScrollPane sp = new JScrollPane(logArea);
            add(sp, BorderLayout.CENTER);

            startBtn.addActionListener(e -> {
                if (running) stop();
                else start();
            });
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append(now() + "  " + msg + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }

        void start() {
            final int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (Exception e) {
                log("端口不是数字");
                return;
            }
            pin = String.format("%06d", new Random().nextInt(900000) + 100000);
            pinLabel.setText(pin);
            running = true;
            startBtn.setText("停止");
            try {
                robot = new Robot();
            } catch (Throwable t) {
                log("无法创建 Robot（需要图形环境）: " + t.getMessage());
                running = false;
                startBtn.setText("开始监听");
                return;
            }
            try {
                server = new ServerSocket(port);
            } catch (Throwable t) {
                log("监听失败: " + t.getMessage());
                running = false;
                startBtn.setText("开始监听");
                return;
            }
            status.setText("监听中 · 端口 " + port + " · PIN " + pin);
            log("已开始监听 " + port + "，把本机 IP、端口和 PIN 告诉控制端");

            acceptThread = new Thread(() -> {
                while (running) {
                    try {
                        Socket s = server.accept();
                        s.setTcpNoDelay(true);
                        new Thread(() -> serve(s), "vanta-pc-serve").start();
                    } catch (Throwable t) {
                        if (running) log("accept 结束: " + t.getMessage());
                        return;
                    }
                }
            }, "vanta-pc-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }

        private void serve(Socket s) {
            Link l = null;
            try {
                l = new Link(s);
                l.setTimeout(15000);
                Link.Frame f = l.read();
                if (f.type != Proto.T_HELLO) {
                    log("首帧不是 HELLO: " + Proto.typeName(f.type));
                    s.close();
                    return;
                }
                Link.R r = new Link.R(f.data);
                int ver = r.i();
                String name = r.utf();
                String givenPin = r.utf();
                Link.W resp = new Link.W();
                if (ver != Proto.VERSION) {
                    resp.i(Proto.ST_VERSION).utf("").i(0).i(0).i(0).i(0).utf("协议版本不匹配");
                    l.send(Proto.T_HELLO_RESP, resp.toByteArray());
                    s.close();
                    return;
                }
                if (pin.length() > 0 && !pin.equals(givenPin)) {
                    resp.i(Proto.ST_BAD_PIN).utf("").i(0).i(0).i(0).i(0).utf("PIN 错误");
                    l.send(Proto.T_HELLO_RESP, resp.toByteArray());
                    log("拒绝 " + name + "：PIN 错误");
                    s.close();
                    return;
                }
                Dimension sc = Toolkit.getDefaultToolkit().getScreenSize();
                resp.i(Proto.ST_OK).utf("PC " + System.getProperty("user.name"))
                        .i(0).i(sc.width).i(sc.height).i(0).utf("ok");
                l.send(Proto.T_HELLO_RESP, resp.toByteArray());
                l.setTimeout(0);
                link = l;
                clientVideoW = sc.width;
                clientVideoH = sc.height;
                log("控制端 " + name + " 已接入（" + sc.width + "x" + sc.height + "）");
                status.setText("正在被控制 · " + name);
                startCapture(l);
                inputLoop(l);
            } catch (Throwable t) {
                log("会话结束: " + t.getMessage());
            } finally {
                stopCapture();
                if (l != null) l.close();
                link = null;
                status.setText("监听中 · 等待控制端");
            }
        }

        private void startCapture(final Link l) {
            stopCapture();
            captureThread = new Thread(() -> {
                Dimension sc = Toolkit.getDefaultToolkit().getScreenSize();
                int maxW = Math.min(sc.width, 1600);
                long interval = 100; // 10fps
                long pts = 0;
                try {
                    while (running && link == l) {
                        long t0 = System.currentTimeMillis();
                        BufferedImage shot = robot.createScreenCapture(
                                new Rectangle(0, 0, sc.width, sc.height));
                        BufferedImage scaled = shot;
                        if (shot.getWidth() > maxW) {
                            int w = maxW;
                            int h = (int) (shot.getHeight() * (maxW / (double) shot.getWidth()));
                            scaled = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
                            Graphics2D g = scaled.createGraphics();
                            g.drawImage(shot.getScaledInstance(w, h, Image.SCALE_FAST), 0, 0, null);
                            g.dispose();
                        }
                        byte[] jpeg = toJpeg(scaled, 0.55f);
                        if (jpeg != null) {
                            Link.W w = new Link.W();
                            pts += interval * 1000;
                            w.i(scaled.getWidth()).i(scaled.getHeight()).l(pts).bytes(jpeg);
                            l.send(Proto.T_JPEG_FRAME, w.toByteArray());
                        }
                        long dt = System.currentTimeMillis() - t0;
                        Thread.sleep(Math.max(0, interval - dt));
                    }
                } catch (Throwable t) {
                    log("画面推送结束: " + t.getMessage());
                }
            }, "vanta-pc-capture");
            captureThread.setDaemon(true);
            captureThread.start();
        }

        private void stopCapture() {
            Thread t = captureThread;
            captureThread = null;
            if (t != null) t.interrupt();
        }

        /** 处理来自手机的操作指令。 */
        private void inputLoop(Link l) {
            try {
                while (running && link == l) {
                    Link.Frame f = l.read();
                    Link.R r = new Link.R(f.data);
                    switch (f.type) {
                        case Proto.T_TOUCH: {
                            int n = r.i();
                            if (n <= 0) {
                                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                                break;
                            }
                            int id = r.i();
                            float x = r.f();
                            float y = r.f();
                            Dimension sc = Toolkit.getDefaultToolkit().getScreenSize();
                            int px = (int) (x / clientVideoW * sc.width);
                            int py = (int) (y / clientVideoH * sc.height);
                            robot.mouseMove(Math.max(0, Math.min(sc.width - 1, px)),
                                    Math.max(0, Math.min(sc.height - 1, py)));
                            if (allowControl.isSelected()) {
                                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                            }
                            break;
                        }
                        case Proto.T_KEY: {
                            int code = r.i();
                            int action = r.i();
                            if (action != 0 || !allowControl.isSelected()) break;
                            if (code == 4) robot.keyPress(KeyEvent.VK_ESCAPE);
                            else if (code == 3) robot.keyPress(KeyEvent.VK_HOME);
                            else if (code == 67) robot.keyPress(KeyEvent.VK_BACK_SPACE);
                            else if (code == 187) robot.keyPress(KeyEvent.VK_TAB);
                            robot.keyRelease(code == 4 ? KeyEvent.VK_ESCAPE
                                    : code == 3 ? KeyEvent.VK_HOME
                                    : code == 67 ? KeyEvent.VK_BACK_SPACE : KeyEvent.VK_TAB);
                            break;
                        }
                        case Proto.T_TEXT: {
                            String text = r.utf();
                            if (!allowControl.isSelected()) break;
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
                            String text = r.utf();
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(text), null);
                            log("对端写入剪贴板 (" + text.length() + " 字)");
                            break;
                        }
                        case Proto.T_FILE_BEGIN: {
                            String name = r.utf();
                            long size = r.l();
                            log("对端要推送文件 " + name + "（" + (size / 1024) + " KB），暂不支持接收");
                            break;
                        }
                        case Proto.T_BYE:
                            log("控制端断开");
                            return;
                        case Proto.T_PING:
                            l.send(Proto.T_PONG, new byte[0]);
                            break;
                        default:
                            break;
                    }
                }
            } catch (Throwable t) {
                if (running) log("指令通道结束: " + t.getMessage());
            }
        }

        void stop() {
            running = false;
            stopCapture();
            Link l = link;
            link = null;
            if (l != null) {
                try {
                    l.send(Proto.T_BYE, new byte[0]);
                } catch (Throwable ignored) {
                }
                l.close();
            }
            ServerSocket ss = server;
            server = null;
            if (ss != null) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
            }
            startBtn.setText("开始监听");
            status.setText("已停止");
            log("已停止监听");
        }

        void shutdown() {
            stop();
        }
    }

    /* ============================================================ */
    /*                  画面控件（等比居中显示 JPEG）                 */
    /* ============================================================ */

    static final class VideoPanel extends JPanel {
        private BufferedImage image;

        VideoPanel() {
            setPreferredSize(new Dimension(960, 540));
            setBackground(new Color(0x0E1116));
        }

        void setImage(BufferedImage img) {
            this.image = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (image == null) {
                g.setColor(new Color(0x9A9386));
                g.drawString("等待画面…（先在左侧连接手机，或让对方连本机）", 24, 40);
                return;
            }
            double scale = Math.min(getWidth() / (double) image.getWidth(),
                    getHeight() / (double) image.getHeight());
            int w = (int) (image.getWidth() * scale);
            int h = (int) (image.getHeight() * scale);
            int x = (getWidth() - w) / 2;
            int y = (getHeight() - h) / 2;
            g.drawImage(image, x, y, w, h, null);
        }

        /** 控件坐标 → 被控端像素坐标。 */
        int[] toRemote(int mx, int my, int remoteW, int remoteH) {
            if (image == null) return new int[]{0, 0};
            double scale = Math.min(getWidth() / (double) image.getWidth(),
                    getHeight() / (double) image.getHeight());
            int w = (int) (image.getWidth() * scale);
            int h = (int) (image.getHeight() * scale);
            int x = (getWidth() - w) / 2;
            int y = (getHeight() - h) / 2;
            double rx = (mx - x) / scale;
            double ry = (my - y) / scale;
            int[] out = new int[]{
                    (int) Math.max(0, Math.min(remoteW, rx)),
                    (int) Math.max(0, Math.min(remoteH, ry))
            };
            return out;
        }
    }
}
