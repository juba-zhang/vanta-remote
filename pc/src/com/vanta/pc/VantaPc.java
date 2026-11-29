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
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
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
import java.util.Arrays;
import java.util.Date;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * VANTA PC 客户端（纯 Java，无第三方依赖）。
 *
 * 界面与安卓端同一套设计语言：暗色暖调 + 金色强调 + 苹方字体 + 照片背景卡。
 * 两页：控制手机 / 被手机控制，顶部「VANTA / 远程控制」+ 胶囊分段。
 *
 * 画面：PC 没有不可靠的 H.264 解码器，所以两端约定 JPEG 帧模式（T_VIDEO_FMT / T_JPEG_FRAME）。
 */
public final class VantaPc extends JFrame {

    static final String VERSION = "1.6";

    private final RootPanel rootPanel = new RootPanel();

    public VantaPc() {
        super("VANTA PC " + VERSION);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1180, 800);
        setMinimumSize(new Dimension(960, 640));
        setLocationRelativeTo(null);
        setContentPane(rootPanel);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                rootPanel.shutdown();
            }
        });
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new VantaPc().setVisible(true));
    }

    /* ============================================================ */
    /*                  设计系统（对齐安卓 ui/Ui.java）               */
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

        static int CARD_RADIUS = 22;
        static int ROW_RADIUS = 14;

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
            base = new Font("SansSerif", Font.PLAIN, 13);
            medium = new Font("SansSerif", Font.BOLD, 13);
            try {
                base = loadFont("/vanta/fonts/PingFangSC-Regular.ttf", 13, Font.PLAIN);
            } catch (Throwable ignored) {
            }
            try {
                medium = loadFont("/vanta/fonts/PingFangSC-Medium.ttf", 13, Font.BOLD);
            } catch (Throwable ignored) {
            }
        }

        private static Font loadFont(String res, float size, int style) {
            try (InputStream in = VantaPc.class.getResourceAsStream(res)) {
                if (in == null) throw new FontFormatException("缺资源 " + res);
                Font f = Font.createFont(Font.TRUETYPE_FONT, in);
                return f.deriveFont(style, size);
            } catch (Throwable t) {
                return new Font("SansSerif", style, (int) size);
            }
        }

        /** 指定字号的苹方。 */
        static Font font(float size) {
            return font().deriveFont(size);
        }

        static Font fontMedium(float size) {
            return fontMedium().deriveFont(size);
        }

        static void applyAntialias(Graphics2D g) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        }

        static void fillRound(Graphics2D g, Color color, int x, int y, int w, int h, int r) {
            g.setColor(color);
            g.fill(new RoundRectangle2D.Float(x, y, w, h, r, r));
        }

        static void strokeRound(Graphics2D g, Color color, int x, int y, int w, int h, int r) {
            g.setColor(color);
            g.setStroke(new BasicStroke(1f));
            g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, r, r));
        }

        /** 内嵌的封面图（随 jar 打包）。 */
        static BufferedImage image(String name) {
            try (InputStream in = VantaPc.class.getResourceAsStream("/vanta/bg/" + name)) {
                if (in == null) return null;
                return ImageIO.read(in);
            } catch (Throwable t) {
                return null;
            }
        }

        static BufferedImage cover(BufferedImage src, int w, int h) {
            if (src == null || w <= 0 || h <= 0) return null;
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            applyAntialias(g);
            double s = Math.max(w / (double) src.getWidth(), h / (double) src.getHeight());
            int dw = (int) Math.ceil(src.getWidth() * s);
            int dh = (int) Math.ceil(src.getHeight() * s);
            g.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            g.dispose();
            return out;
        }
    }

    /** 圆角卡片容器。 */
    static final class Card extends JPanel {
        boolean filled = true;

        Card(int radius) {
            setOpaque(false);
            setLayout(new BorderLayout());
            setBorder(new EmptyBorder(16, 16, 16, 16));
        }

        Card() {
            this(Theme.CARD_RADIUS);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            if (filled) {
                Theme.fillRound(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), Theme.CARD_RADIUS);
                Theme.strokeRound(g2, Theme.STROKE, 0, 0, getWidth(), getHeight(), Theme.CARD_RADIUS);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 胶囊按钮：金色主按钮 / 深色次按钮 / 暗红危险按钮。 */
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
            setFocusable(true);
            setFont(Theme.fontMedium(14f));
            setPreferredSize(new Dimension(120, 38));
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

        void setText(String t) {
            this.text = t;
            repaint();
        }

        @Override
        public void setEnabled(boolean en) {
            super.setEnabled(en);
            setCursor(en ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            setForeground(Theme.TEXT_FAINT);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            int h = getHeight();
            int rad = h;
            Color fill;
            Color textColor;
            switch (kind) {
                case PRIMARY:
                    fill = pressed ? Theme.ACCENT_2 : (hover ? Theme.ACCENT_2 : Theme.ACCENT);
                    textColor = Theme.ACCENT_FG;
                    break;
                case DANGER:
                    fill = pressed ? new Color(0x4A2626) : Theme.DANGER_BG;
                    textColor = new Color(0xF0C9C9);
                    break;
                case GHOST:
                    fill = hover ? new Color(0x2A3038) : new Color(0x00000000);
                    textColor = Theme.TEXT_DIM;
                    break;
                default:
                    fill = pressed ? Theme.SURFACE : (hover ? new Color(0x2A3038) : Theme.SURFACE_2);
                    textColor = Theme.TEXT;
                    break;
            }
            if (!isEnabled()) {
                fill = new Color(0x1C2229);
                textColor = Theme.TEXT_FAINT;
            }
            Theme.fillRound(g2, fill, 0, 0, getWidth(), h, rad);
            if (kind == Kind.DANGER) {
                Theme.strokeRound(g2, new Color(0x6E3A3A), 0, 0, getWidth(), h, rad);
            }
            g2.setFont(Theme.fontMedium(14f));
            g2.setColor(textColor);
            int tw = g2.getFontMetrics().stringWidth(text);
            int th = g2.getFontMetrics().getAscent();
            g2.drawString(text, (getWidth() - tw) / 2, (h + th) / 2 - 3);
            g2.dispose();
        }
    }

    /** 胶囊分段选择器（主控端 / 被控端）。 */
    static final class Segmented extends JComponent {
        private final String[] labels;
        private int selected;
        private Runnable onChange;

        Segmented(String[] labels, int initial) {
            this.labels = labels;
            this.selected = initial;
            setPreferredSize(new Dimension(260, 44));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    int idx = e.getX() * labels.length / Math.max(1, getWidth());
                    if (idx < 0) idx = 0;
                    if (idx >= labels.length) idx = labels.length - 1;
                    setSelected(idx);
                }
            });
        }

        void setSelected(int idx) {
            if (idx == selected) return;
            selected = idx;
            repaint();
            if (onChange != null) onChange.run();
        }

        Segmented onChange(Runnable r) {
            this.onChange = r;
            return this;
        }

        int selected() {
            return selected;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            Theme.fillRound(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), getHeight());
            int pad = 4;
            int segW = (getWidth() - pad * 2) / labels.length;
            for (int i = 0; i < labels.length; i++) {
                int x = pad + i * segW;
                if (i == selected) {
                    Theme.fillRound(g2, Theme.ACCENT, x, pad, segW, getHeight() - pad * 2,
                            getHeight() - pad * 2);
                }
                g2.setFont(Theme.fontMedium(13f));
                g2.setColor(i == selected ? Theme.ACCENT_FG : Theme.TEXT_DIM);
                String s = labels[i];
                int tw = g2.getFontMetrics().stringWidth(s);
                g2.drawString(s, x + (segW - tw) / 2, (getHeight() + g2.getFontMetrics().getAscent()) / 2 - 2);
            }
            g2.dispose();
        }
    }

    /** 照片背景的 hero 卡：整图 + 45% 黑罩 + 底部文案。 */
    static final class HeroCard extends JComponent {
        private final String imageName;
        private final String kicker;
        private final String title;
        private final String sub;
        private Runnable onClick;
        private boolean hover;

        HeroCard(String imageName, String kicker, String title, String sub) {
            this.imageName = imageName;
            this.kicker = kicker;
            this.title = title;
            this.sub = sub;
            setPreferredSize(new Dimension(520, 168));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (onClick != null) onClick.run();
                }
            });
        }

        HeroCard onClick(Runnable r) {
            this.onClick = r;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D clip = new RoundRectangle2D.Float(0, 0, w, h, Theme.CARD_RADIUS, Theme.CARD_RADIUS);
            g2.setClip(clip);
            BufferedImage img = Theme.cover(Theme.image(imageName), w, h);
            if (img != null) {
                g2.drawImage(img, 0, 0, null);
            } else {
                g2.setColor(new Color(0x14181F));
                g2.fillRect(0, 0, w, h);
            }
            g2.setColor(new Color(0, 0, 0, hover ? 150 : 140));
            g2.fillRect(0, 0, w, h);
            g2.setClip(null);

            int pad = 20;
            int baseY = h - pad;
            g2.setFont(Theme.fontMedium(12f));
            g2.setColor(Theme.ACCENT);
            baseY -= g2.getFontMetrics().getHeight() - 4;
            g2.drawString(kicker, pad, baseY);

            g2.setFont(Theme.fontMedium(21f));
            g2.setColor(Theme.TEXT);
            baseY -= 10;
            baseY -= g2.getFontMetrics().getDescent();
            g2.drawString(title, pad, baseY);

            g2.setFont(Theme.font(12.5f));
            g2.setColor(new Color(0xD9F3EFE6, true));
            baseY -= g2.getFontMetrics().getHeight();
            g2.drawString(sub, pad, baseY);

            Theme.strokeRound(g2, new Color(0x40F3EFE6, true), 0, 0, w, h, Theme.CARD_RADIUS);
            g2.dispose();
        }
    }

    /** 圆角输入框。 */
    static final class RoundField extends JTextField {
        RoundField(String text, int cols) {
            super(text, cols);
            setOpaque(false);
            setFont(Theme.font(14f));
            setForeground(Theme.TEXT);
            setCaretColor(Theme.ACCENT);
            setBorder(new EmptyBorder(10, 14, 10, 14));
            setPreferredSize(new Dimension(120, 40));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            Theme.fillRound(g2, Theme.SURFACE, 0, 0, getWidth(), getHeight(), Theme.ROW_RADIUS);
            Theme.strokeRound(g2, hasFocus() ? Theme.ACCENT : Theme.STROKE,
                    0, 0, getWidth(), getHeight(), Theme.ROW_RADIUS);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 画面控件：等比居中显示 JPEG，圆角裁切。 */
    static final class VideoPanel extends JPanel {
        private BufferedImage image;
        private String hint = "等待画面…";

        VideoPanel() {
            setOpaque(false);
            setPreferredSize(new Dimension(900, 520));
            setBackground(Theme.BG);
        }

        void setImage(BufferedImage img) {
            this.image = img;
            repaint();
        }

        void setHint(String h) {
            this.hint = h;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D clip = new RoundRectangle2D.Float(0, 0, w, h, Theme.CARD_RADIUS, Theme.CARD_RADIUS);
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
                g2.setFont(Theme.fontMedium(12f));
                g2.setColor(Theme.ACCENT);
                String k = "发起连接";
                g2.drawString(k, 24, h - 66);
                g2.setFont(Theme.fontMedium(21f));
                g2.setColor(Theme.TEXT);
                g2.drawString("看另一台手机的屏幕", 24, h - 38);
                g2.setFont(Theme.font(12.5f));
                g2.setColor(new Color(0xD9F3EFE6, true));
                g2.drawString(hint, 24, h - 16);
            } else {
                double scale = Math.min(w / (double) image.getWidth(), h / (double) image.getHeight());
                int dw = (int) (image.getWidth() * scale);
                int dh = (int) (image.getHeight() * scale);
                g2.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            }
            g2.setClip(null);
            Theme.strokeRound(g2, Theme.STROKE, 0, 0, w, h, Theme.CARD_RADIUS);
            g2.dispose();
        }

        /** 控件坐标 → 远端像素坐标（考虑等比黑边）。 */
        int[] toRemote(int mx, int my, int rw, int rh) {
            if (image == null) return new int[]{0, 0};
            double scale = Math.min(getWidth() / (double) image.getWidth(),
                    getHeight() / (double) image.getHeight());
            int dw = (int) (image.getWidth() * scale);
            int dh = (int) (image.getHeight() * scale);
            int ox = (getWidth() - dw) / 2;
            int oy = (getHeight() - dh) / 2;
            return new int[]{
                    (int) Math.max(0, Math.min(rw, (mx - ox) / scale)),
                    (int) Math.max(0, Math.min(rh, (my - oy) / scale))
            };
        }
    }

    /* ============================================================ */
    /*                         根面板                                */
    /* ============================================================ */

    static final class RootPanel extends JPanel {
        private final CardLayout cards = new CardLayout();
        private final JPanel deck = new JPanel(cards);
        private final JLabel roleChip = new JLabel("主控");

        private final ControllerView controller = new ControllerView();
        private final HostView host = new HostView();

        RootPanel() {
            setLayout(new BorderLayout());
            setBackground(Theme.BG);

            JPanel head = new JPanel(new BorderLayout());
            head.setOpaque(false);
            head.setBorder(new EmptyBorder(20, 24, 8, 24));

            JPanel titles = new JPanel();
            titles.setOpaque(false);
            titles.setLayout(new javax.swing.BoxLayout(titles, javax.swing.BoxLayout.Y_AXIS));
            JLabel kicker = new JLabel("VANTA");
            kicker.setFont(Theme.fontMedium(12f));
            kicker.setForeground(Theme.ACCENT);
            kicker.setBorder(new EmptyBorder(0, 0, 2, 0));
            titles.add(kicker);
            JLabel title = new JLabel("远程控制");
            title.setFont(Theme.fontMedium(26f));
            title.setForeground(Theme.TEXT);
            titles.add(title);
            head.add(titles, BorderLayout.WEST);

            roleChip.setFont(Theme.fontMedium(12f));
            roleChip.setForeground(Theme.TEXT_DIM);
            roleChip.setBorder(new EmptyBorder(6, 12, 6, 12));
            roleChip.setOpaque(false);
            roleChip.setUI(new javax.swing.plaf.basic.BasicLabelUI() {
                @Override
                public void paint(Graphics g, JComponent c) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    Theme.applyAntialias(g2);
                    Theme.fillRound(g2, Theme.SURFACE, 0, 0, c.getWidth(), c.getHeight(), c.getHeight());
                    Theme.strokeRound(g2, Theme.STROKE, 0, 0, c.getWidth(), c.getHeight(), c.getHeight());
                    g2.dispose();
                    super.paint(g, c);
                }
            });
            JPanel chipWrap = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 6));
            chipWrap.setOpaque(false);
            chipWrap.add(roleChip);
            head.add(chipWrap, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);

            JPanel center = new JPanel(new BorderLayout(0, 10));
            center.setOpaque(false);
            center.setBorder(new EmptyBorder(4, 24, 16, 24));

            Segmented seg = new Segmented(new String[]{"控制手机", "被手机控制"}, 0);
            JPanel segWrap = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 6));
            segWrap.setOpaque(false);
            segWrap.add(seg);
            center.add(segWrap, BorderLayout.NORTH);

            controller.setHostAction(() -> {
                seg.repaint();
            });
            deck.add(controller, "controller");
            deck.add(host, "host");
            deck.setOpaque(false);
            center.add(deck, BorderLayout.CENTER);
            add(center, BorderLayout.CENTER);

            seg.onChange(() -> {
                boolean isController = seg.selected() == 0;
                cards.show(deck, isController ? "controller" : "host");
                roleChip.setText(isController ? "主控" : "被控");
                roleChip.setForeground(isController ? Theme.TEXT_DIM : Theme.ACCENT);
                if (!isController) {
                    host.onShown();
                }
            });
        }

        void shutdown() {
            controller.disconnect();
            host.stop();
        }
    }

    /* ============================================================ */
    /*                      ① 控制手机                              */
    /* ============================================================ */

    static final class ControllerView extends JPanel {
        private final RoundField hostField = new RoundField("192.168.1.23", 14);
        private final RoundField portField = new RoundField("8899", 5);
        private final RoundField deviceField = new RoundField("", 8);
        private final JTextField pinField = new RoundField("", 6);
        private final PillButton connectBtn = new PillButton("连接", PillButton.Kind.PRIMARY);
        private final JLabel status = new JLabel("未连接");
        private final JLabel relayHint = new JLabel("未勾选时走局域网直连");
        private final VideoPanel video = new VideoPanel();
        private final JTextArea logArea = new JTextArea();

        private boolean relayMode;
        private Runnable hostAction;
        private volatile Link link;
        private volatile boolean running;
        private volatile int remoteW = 1600;
        private volatile int remoteH = 900;
        private final ExecutorService decodeExec = Executors.newSingleThreadExecutor();

        ControllerView() {
            setLayout(new BorderLayout(0, 10));
            setOpaque(false);

            JPanel left = new JPanel();
            left.setOpaque(false);
            left.setLayout(new javax.swing.BoxLayout(left, javax.swing.BoxLayout.Y_AXIS));
            left.setPreferredSize(new Dimension(360, 0));

            Card connectCard = new Card();
            connectCard.setLayout(new javax.swing.BoxLayout(connectCard, javax.swing.BoxLayout.Y_AXIS));
            connectCard.add(label("连接方式", 12f, Theme.TEXT_DIM, true));
            Segmented mode = new Segmented(new String[]{"局域网", "公网中继"}, 0);
            mode.setPreferredSize(new Dimension(300, 40));
            mode.onChange(() -> {
                relayMode = mode.selected() == 1;
                relayHint.setText(relayMode ? "填中继地址、端口、设备码" : "填被控端局域网 IP 与端口");
                deviceField.setEnabled(relayMode);
            });
            connectCard.add(gap(8));
            connectCard.add(mode);
            connectCard.add(gap(6));

            connectCard.add(label("地址", 12f, Theme.TEXT_DIM, false));
            connectCard.add(gap(4));
            connectCard.add(hostField);
            connectCard.add(gap(8));

            JPanel row = new JPanel(new java.awt.GridLayout(1, 2, 8, 0));
            row.setOpaque(false);
            JPanel c1 = new JPanel();
            c1.setOpaque(false);
            c1.setLayout(new javax.swing.BoxLayout(c1, javax.swing.BoxLayout.Y_AXIS));
            c1.add(label("端口", 12f, Theme.TEXT_DIM, false));
            c1.add(gap(4));
            c1.add(portField);
            JPanel c2 = new JPanel();
            c2.setOpaque(false);
            c2.setLayout(new javax.swing.BoxLayout(c2, javax.swing.BoxLayout.Y_AXIS));
            c2.add(label("PIN", 12f, Theme.TEXT_DIM, false));
            c2.add(gap(4));
            c2.add(pinField);
            row.add(c1);
            row.add(c2);
            connectCard.add(row);
            connectCard.add(gap(8));

            connectCard.add(label("设备码（中继模式用）", 12f, Theme.TEXT_DIM, false));
            connectCard.add(gap(4));
            connectCard.add(deviceField);
            connectCard.add(gap(6));
            relayHint.setFont(Theme.font(11.5f));
            relayHint.setForeground(Theme.TEXT_FAINT);
            connectCard.add(relayHint);
            connectCard.add(gap(10));
            connectCard.add(connectBtn);
            connectCard.add(gap(8));
            status.setFont(Theme.font(12.5f));
            status.setForeground(Theme.WARN);
            connectCard.add(status);
            left.add(connectCard);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            JLabel logTitle = label("运行日志", 13f, Theme.TEXT, true);
            logCard.add(logTitle, BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(11.5f));
            logArea.setForeground(Theme.TEXT_DIM);
            logArea.setLineWrap(true);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            ls.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            logCard.add(ls, BorderLayout.CENTER);
            left.add(logCard);

            JPanel main = new JPanel(new BorderLayout(0, 10));
            main.setOpaque(false);

            Card videoCard = new Card(Theme.CARD_RADIUS);
            videoCard.setLayout(new BorderLayout());
            videoCard.add(video, BorderLayout.CENTER);
            main.add(videoCard, BorderLayout.CENTER);

            JPanel toolbar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 4));
            toolbar.setOpaque(false);
            toolbar.add(new PillButton("返回", PillButton.Kind.SECONDARY).onClick(() -> sendKey(4)));
            toolbar.add(new PillButton("主页", PillButton.Kind.SECONDARY).onClick(() -> sendKey(3)));
            toolbar.add(new PillButton("最近", PillButton.Kind.SECONDARY).onClick(() -> sendKey(187)));
            toolbar.add(new PillButton("文字", PillButton.Kind.SECONDARY).onClick(this::sendTextDialog));
            toolbar.add(new PillButton("剪贴板", PillButton.Kind.SECONDARY).onClick(this::readClipboard));
            toolbar.add(new PillButton("推文件", PillButton.Kind.SECONDARY).onClick(this::sendFileDialog));
            PillButton disconnect = new PillButton("断开", PillButton.Kind.DANGER);
            disconnect.onClick(() -> {
                if (running) disconnect();
            });
            toolbar.add(disconnect);
            main.add(toolbar, BorderLayout.SOUTH);

            add(left, BorderLayout.WEST);
            add(main, BorderLayout.CENTER);

            connectBtn.onClick(() -> {
                if (running) disconnect();
                else connect();
            });

            video.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    video.requestFocusInWindow();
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
            video.setFocusable(true);
            video.addKeyListener(new KeyAdapter() {
                @Override
                public void keyTyped(KeyEvent e) {
                    char c = e.getKeyChar();
                    if (c >= 32 && c < 127) sendText(String.valueOf(c));
                }

                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) sendKey(4);
                }
            });
        }

        void setHostAction(Runnable r) {
            this.hostAction = r;
        }

        private static JLabel label(String text, float size, Color color, boolean medium) {
            JLabel l = new JLabel(text);
            l.setFont(medium ? Theme.fontMedium(size) : Theme.font(size));
            l.setForeground(color);
            return l;
        }

        private static JComponent gap(int h) {
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setPreferredSize(new Dimension(1, h));
            return p;
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append("[" + now() + "] " + msg + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }

        void connect() {
            final String host = hostField.getText().trim();
            final int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (Exception e) {
                log("端口不是数字");
                return;
            }
            final String pin = new String(pinField.getText());
            final boolean relay = relayMode;
            final boolean tls = true;
            final String device = deviceField.getText().trim();
            running = true;
            status.setText("连接中…");
            log("连接 " + host + ":" + port + (relay ? "（中继）" : "（局域网）"));
            new Thread(() -> {
                Link l = null;
                try {
                    java.net.Socket s;
                    if (relay) {
                        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
                        s = o.socket;
                        RelayClient.pair(s, "ctrl", device, pin, "vanta-pc", 20000);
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
                    remoteW = r.i();
                    remoteH = r.i();
                    r.i();
                    String msg = r.utf();
                    if (st != Proto.ST_OK) throw new java.io.IOException(Proto.statusName(st) + " " + msg);
                    l.setTimeout(0);
                    link = l;
                    final String name = dev;
                    SwingUtilities.invokeLater(() -> {
                        status.setForeground(Theme.OK);
                        status.setText("已连接 " + name + "  " + remoteW + "x" + remoteH);
                        connectBtn.setEnabled(true);
                    });
                    log("已连接 " + dev + "（" + remoteW + "x" + remoteH + "）");
                    l.send(Proto.T_VIDEO_FMT, new Link.W().i(2).toByteArray());
                    readLoop(l);
                } catch (Throwable t) {
                    log("连接失败: " + t.getMessage());
                    SwingUtilities.invokeLater(() -> {
                        status.setForeground(Theme.DANGER);
                        status.setText("连接失败: " + t.getMessage());
                    });
                    running = false;
                    try {
                        if (link != null) link.close();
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
            SwingUtilities.invokeLater(() -> {
                status.setForeground(Theme.WARN);
                status.setText("已断开");
            });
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
                                try {
                                    BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
                                    if (img != null) SwingUtilities.invokeLater(() -> video.setImage(img));
                                } catch (Throwable ignored) {
                                }
                            });
                            break;
                        }
                        case Proto.T_VIDEO_CONFIG: {
                            log("对端在发编码流画面（H.264/H.265），PC 无法解码，已再次请求 JPEG");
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
                        case Proto.T_LOG:
                            log("对端: " + r.utf());
                            break;
                        case Proto.T_CLIP_DATA: {
                            String text = r.utf();
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(text), null);
                            log("已取到对端剪贴板（已复制到本机）");
                            break;
                        }
                        case Proto.T_BYE:
                            throw new java.io.IOException("对端结束了会话");
                        default:
                            break;
                    }
                }
            } catch (Throwable t) {
                if (running) log("连接中断: " + t.getMessage());
            } finally {
                running = false;
                SwingUtilities.invokeLater(() -> {
                    status.setForeground(Theme.WARN);
                    status.setText("已断开");
                });
            }
        }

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
            } catch (Exception ex) {
                log("发送触摸失败: " + ex.getMessage());
            }
        }

        private void sendKey(int keyCode) {
            Link l = link;
            if (l == null) return;
            try {
                l.send(Proto.T_KEY, new Link.W().i(keyCode).i(0).toByteArray());
                l.send(Proto.T_KEY, new Link.W().i(keyCode).i(1).toByteArray());
                log("发送按键 " + keyCode);
            } catch (Exception e) {
                log("发送按键失败: " + e.getMessage());
            }
        }

        private void sendText(String text) {
            Link l = link;
            if (l == null) return;
            try {
                l.send(Proto.T_TEXT, new Link.W().utf(text).toByteArray());
            } catch (Exception e) {
                log("发送文字失败: " + e.getMessage());
            }
        }

        private void sendTextDialog() {
            String s = JOptionPane.showInputDialog(this, "要输入到手机的文字：");
            if (s != null && s.length() > 0) sendText(s);
        }

        private void readClipboard() {
            Link l = link;
            if (l == null) return;
            try {
                l.send(Proto.T_CLIP_GET, new byte[0]);
                log("已请求对端剪贴板");
            } catch (Exception e) {
                log("请求失败: " + e.getMessage());
            }
        }

        private void sendFileDialog() {
            Link l = link;
            if (l == null) {
                log("未连接");
                return;
            }
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
            final File file = fc.getSelectedFile();
            if (file == null) return;
            new Thread(() -> {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(file);
                    l.send(Proto.T_FILE_BEGIN,
                            new Link.W().utf(file.getName()).l(file.length()).toByteArray());
                    byte[] buf = new byte[48 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        l.send(Proto.T_FILE_CHUNK,
                                new Link.W().bytes(Arrays.copyOf(buf, n)).toByteArray());
                    }
                    in.close();
                    l.send(Proto.T_FILE_END, new byte[0]);
                    log("已推送 " + file.getName() + "（" + (file.length() / 1024) + " KB）");
                } catch (Throwable t) {
                    log("推送失败: " + t.getMessage());
                }
            }, "vanta-pc-push").start();
        }
    }

    /* ============================================================ */
    /*                      ② 被手机控制                            */
    /* ============================================================ */

    static final class HostView extends JPanel {
        private final RoundField portField = new RoundField("9200", 6);
        private PinCard pinCardRef;
        private final PillButton startBtn = new PillButton("开始监听", PillButton.Kind.PRIMARY);
        private final JLabel status = new JLabel("未启动");
        private final JTextArea logArea = new JTextArea();
        private final VideoPanel preview = new VideoPanel();

        private volatile boolean running;
        private volatile String pin = "";
        private ServerSocketLike server;
        private volatile Link link;
        private Thread captureThread;
        private Robot robot;
        private volatile int clientVideoW = 1920;
        private volatile int clientVideoH = 1080;

        HostView() {
            setLayout(new BorderLayout(0, 10));
            setOpaque(false);

            PinCard card = new PinCard();
            JPanel row = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 10, 0));
            row.setOpaque(false);
            row.add(label("端口", 12f, new Color(0xD9F3EFE6, true), false));
            row.add(portField);
            card.add(row);
            JPanel btns = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
            btns.setOpaque(false);
            btns.add(startBtn);
            card.add(btns);
            card.add(gap(8));
            status.setFont(Theme.font(12.5f));
            status.setForeground(Theme.WARN);
            card.add(status);

            Card logCard = new Card();
            logCard.setLayout(new BorderLayout());
            logCard.add(label("运行日志", 13f, Theme.TEXT, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(Theme.font(11.5f));
            logArea.setForeground(Theme.TEXT_DIM);
            logArea.setLineWrap(true);
            JScrollPane ls = new JScrollPane(logArea);
            ls.setOpaque(false);
            ls.getViewport().setOpaque(false);
            ls.setBorder(new EmptyBorder(6, 0, 0, 0));
            ls.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            logCard.add(ls, BorderLayout.CENTER);

            JPanel left = new JPanel();
            left.setOpaque(false);
            left.setLayout(new javax.swing.BoxLayout(left, javax.swing.BoxLayout.Y_AXIS));
            left.setPreferredSize(new Dimension(360, 0));
            left.add(card);
            left.add(logCard);

            Card previewCard = new Card();
            previewCard.setLayout(new BorderLayout());
            previewCard.add(label("本机画面预览（手机看到的就是这个）", 12f, Theme.TEXT_DIM, false),
                    BorderLayout.NORTH);
            previewCard.add(preview, BorderLayout.CENTER);

            add(left, BorderLayout.WEST);
            add(previewCard, BorderLayout.CENTER);

            pinCardRef = card;
            startBtn.onClick(() -> {
                if (running) stop();
                else start();
            });

            Timer timer = new Timer(1500, e -> {
                if (running && robot != null) {
                    try {
                        Rectangle sc = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
                        BufferedImage shot = robot.createScreenCapture(sc);
                        preview.setImage(shot);
                    } catch (Throwable ignored) {
                    }
                }
            });
            timer.start();
        }

        private static JLabel label(String text, float size, Color color, boolean medium) {
            JLabel l = new JLabel(text);
            l.setFont(medium ? Theme.fontMedium(size) : Theme.font(size));
            l.setForeground(color);
            return l;
        }

        private static JComponent gap(int h) {
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setPreferredSize(new Dimension(1, h));
            return p;
        }

        void onShown() {
            if (!running) {
                pin = String.format("%06d", new Random().nextInt(900000) + 100000);
                if (pinCardRef != null) pinCardRef.setPin(pin);
            }
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append("[" + now() + "] " + msg + "\n");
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
            if (pin.length() == 0) onShown();
            try {
                robot = new Robot();
            } catch (Throwable t) {
                log("无法创建 Robot（需要图形环境）: " + t.getMessage());
                return;
            }
            try {
                server = new ServerSocketLike(port);
            } catch (Throwable t) {
                log("监听失败: " + t.getMessage());
                return;
            }
            running = true;
            startBtn.setText("停止监听");
            if (pinCardRef != null) pinCardRef.setState("监听中");
            status.setForeground(Theme.OK);
            status.setText("监听中 · 端口 " + port + " · PIN " + pin);
            log("已开始监听 " + port + "，把本机 IP、端口与 PIN 告诉手机控制端");

            new Thread(() -> {
                while (running) {
                    try {
                        java.net.Socket s = server.accept();
                        s.setTcpNoDelay(true);
                        new Thread(() -> serve(s), "vanta-pc-serve").start();
                    } catch (Throwable t) {
                        return;
                    }
                }
            }, "vanta-pc-accept").start();
        }

        private void serve(java.net.Socket s) {
            Link l = null;
            try {
                l = new Link(s);
                l.setTimeout(15000);
                Link.Frame f = l.read();
                if (f.type != Proto.T_HELLO) {
                    s.close();
                    return;
                }
                Link.R r = new Link.R(f.data);
                int ver = r.i();
                String name = r.utf();
                String givenPin = r.utf();
                Link.W resp = new Link.W();
                if (!pin.equals(givenPin)) {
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
                SwingUtilities.invokeLater(() -> status.setText("正在被控制 · " + name));
                startCapture(l);
                inputLoop(l);
            } catch (Throwable t) {
                log("会话结束: " + t.getMessage());
            } finally {
                stopCapture();
                if (l != null) l.close();
                link = null;
            }
        }

        private void startCapture(final Link l) {
            stopCapture();
            captureThread = new Thread(() -> {
                Dimension sc = Toolkit.getDefaultToolkit().getScreenSize();
                int maxW = Math.min(sc.width, 1600);
                long pts = 0;
                long interval = 100;
                try {
                    while (running && link == l) {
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
                        byte[] jpeg = toJpeg(scaled, 0.55f);
                        if (jpeg != null) {
                            pts += interval * 1000;
                            l.send(Proto.T_JPEG_FRAME, new Link.W()
                                    .i(scaled.getWidth()).i(scaled.getHeight()).l(pts)
                                    .bytes(jpeg).toByteArray());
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
                            String text = r.utf();
                            Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(new StringSelection(text), null);
                            log("对端写入剪贴板 (" + text.length() + " 字)");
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
            ServerSocketLike ss = server;
            server = null;
            if (ss != null) ss.close();
            startBtn.setText("开始监听");
            status.setForeground(Theme.WARN);
            status.setText("已停止");
            if (pinCardRef != null) pinCardRef.setState("未启动");
            log("已停止监听");
        }
    }

    /** 被控端照片卡：bg14 背景 + 本机已就绪 + 大号金色 PIN。 */
    static final class PinCard extends JComponent {
        private String pin = "------";
        private String state = "未启动";
        private JComponent extra;

        PinCard() {
            setOpaque(false);
            setPreferredSize(new Dimension(330, 240));
            setLayout(null);
        }

        void add(JComponent c) {
            this.extra = c;
        }

        void setPin(String p) {
            this.pin = p;
            repaint();
        }

        void setState(String s) {
            this.state = s;
            repaint();
        }

        @Override
        public void doLayout() {
            if (extra != null) {
                extra.setBounds(20, 104, getWidth() - 40, 40);
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.applyAntialias(g2);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D clip = new RoundRectangle2D.Float(0, 0, w, h, Theme.CARD_RADIUS, Theme.CARD_RADIUS);
            g2.setClip(clip);
            BufferedImage bg = Theme.cover(Theme.image("bg14.jpg"), w, h);
            if (bg != null) {
                g2.drawImage(bg, 0, 0, null);
            } else {
                g2.setColor(new Color(0x14181F));
                g2.fillRect(0, 0, w, h);
            }
            g2.setColor(new Color(0, 0, 0, 140));
            g2.fillRect(0, 0, w, h);
            g2.setClip(null);

            g2.setFont(Theme.fontMedium(12f));
            g2.setColor(Theme.ACCENT);
            g2.drawString("本机已就绪 · " + state, 20, 30);

            g2.setFont(Theme.fontMedium(34f));
            g2.setColor(Theme.ACCENT);
            g2.drawString(pin, 20, 82);

            g2.setFont(Theme.font(11.5f));
            g2.setColor(new Color(0xB3F3EFE6, true));
            g2.drawString("把 IP、端口与这串 PIN 给手机控制端", 20, 100);

            Theme.strokeRound(g2, new Color(0x40F3EFE6, true), 0, 0, w, h, Theme.CARD_RADIUS);
            g2.dispose();
        }
    }
    /** 包一层 ServerSocket，避免 HostView 里到处 import。 */
    static final class ServerSocketLike {
        private final java.net.ServerSocket ss;

        ServerSocketLike(int port) throws java.io.IOException {
            ss = new java.net.ServerSocket(port);
        }

        java.net.Socket accept() throws java.io.IOException {
            return ss.accept();
        }

        void close() {
            try {
                ss.close();
            } catch (Throwable ignored) {
            }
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
}
