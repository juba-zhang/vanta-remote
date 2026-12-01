package com.vanta.pc;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.text.SimpleDateFormat;
import com.vanta.remote.net.MiniJson;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * UU 远程风格的界面层：浅色底 + 蓝色主色，自绘标题栏、左侧导航、卡片与开关。
 *
 * <p>配色取自网易 UU 远程客户端：标题栏/侧栏 #F0F5F8，内容区 #FFFFFF，卡片 #F8FBFD，
 * 分隔线 #E6E6E6/#EBEEF0，正文 #191919，次要 #656565，占位 #C3C3C3，主色 #3384FF。
 */
final class UuUi {

    private UuUi() {
    }

    /* ============================ 设计变量 ============================ */

    static final class T {
        static final Color TITLE_BG = new Color(0xF0F5F8);
        static final Color SIDE_BG = new Color(0xF0F5F8);
        static final Color SIDE_SEL = new Color(0xE4E9EB);
        static final Color BG = new Color(0xFFFFFF);
        static final Color PANEL = new Color(0xF8FBFD);
        static final Color PANEL_HOVER = new Color(0xEFF6FE);
        static final Color STROKE = new Color(0xE6E6E6);
        static final Color DIVIDER = new Color(0xEBEEF0);
        static final Color TEXT = new Color(0x191919);
        static final Color TEXT_SUB = new Color(0x656565);
        static final Color TEXT_MUTE = new Color(0xC3C3C3);
        static final Color ACCENT = new Color(0x3384FF);
        static final Color ACCENT_DARK = new Color(0x2A76E8);
        static final Color ACCENT_SOFT = new Color(0xEAF2FF);
        static final Color DANGER = new Color(0xE4584A);
        static final Color OK = new Color(0x22B07D);
        static final Color WARN = new Color(0xE8A33D);
        static final Color VIDEO_BG = new Color(0x14161A);

        static final int SIDEBAR = 240;
        static final int TITLEBAR = 48;
        static final int ROW = 40;
        static final int CARD_RADIUS = 12;

        private static String family;

        private static synchronized String family() {
            if (family == null) {
                family = "Dialog";
                for (String f : new String[]{"Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC",
                        "Noto Sans CJK SC", "SimHei"}) {
                    for (String have : GraphicsEnvironment.getLocalGraphicsEnvironment()
                            .getAvailableFontFamilyNames()) {
                        if (have.equalsIgnoreCase(f)) {
                            family = have;
                            return family;
                        }
                    }
                }
            }
            return family;
        }

        static Font f(float size) {
            return new Font(family(), Font.PLAIN, 10).deriveFont(size);
        }

        static Font b(float size) {
            return new Font(family(), Font.BOLD, 10).deriveFont(size);
        }
    }

    /* ============================ 绘制工具 ============================ */

    static void aa(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    static void fill(Graphics2D g, Color c, int x, int y, int w, int h, int r) {
        g.setColor(c);
        if (r <= 0) {
            g.fillRect(x, y, w, h);
        } else {
            g.fill(new RoundRectangle2D.Float(x, y, w, h, r * 2f, r * 2f));
        }
    }

    static void border(Graphics2D g, Color c, int x, int y, int w, int h, int r) {
        g.setColor(c);
        g.setStroke(new BasicStroke(1f));
        if (r <= 0) {
            g.drawRect(x, y, w - 1, h - 1);
        } else {
            g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, r * 2f, r * 2f));
        }
    }

    static void drawText(Graphics2D g, String s, Font f, Color c, int x, int baseline) {
        g.setFont(f);
        g.setColor(c);
        g.drawString(s, x, baseline);
    }

    static int measure(Graphics g, String s, Font f) {
        return g.getFontMetrics(f).stringWidth(s);
    }

    static JLabel lbl(String s, float size, Color color, boolean bold) {
        JLabel l = new JLabel(s);
        l.setFont(bold ? T.b(size) : T.f(size));
        l.setForeground(color);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    static JPanel row() {
        FlowRow p = new FlowRow();
        p.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        return p;
    }

    /** 高度固定的一行：纵向 BoxLayout 里不会被拉长。 */
    static final class FlowRow extends JPanel {
        FlowRow() {
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }
    }

    /** 列表行：固定高度，底部一条浅分隔线。 */
    static final class ListRow extends JPanel {
        ListRow() {
            setOpaque(false);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setColor(new Color(0xF0F2F5));
            g2.drawLine(4, getHeight() - 1, getWidth() - 4, getHeight() - 1);
            g2.dispose();
        }
    }

    /** 高度固定的纵向容器。 */
    static final class VBox extends JPanel {
        VBox() {
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }
    }

    static JComponent gap(int h) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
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

    /** 竖直居中一个组件。 */
    static JPanel vcenter(Component c) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS));
        p.add(Box.createVerticalGlue());
        p.add(c);
        p.add(Box.createVerticalGlue());
        return p;
    }

    /** 无边框窗口的边缘拖拽缩放：贴着窗口外圈 5px 的位置拖动即可改写尺寸。 */
    static void installResizer(final JFrame frame, final JComponent zone) {
        final int margin = 5;
        final Point press = new Point();
        final Rectangle start = new Rectangle();
        final int[] dir = new int[]{0, 0};
        MouseAdapter h = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                press.setLocation(e.getXOnScreen(), e.getYOnScreen());
                start.setBounds(frame.getBounds());
                dir[0] = e.getX() < margin ? -1 : (e.getX() > zone.getWidth() - margin ? 1 : 0);
                dir[1] = e.getY() < margin ? -1 : (e.getY() > zone.getHeight() - margin ? 1 : 0);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                dir[0] = 0;
                dir[1] = 0;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dir[0] == 0 && dir[1] == 0) {
                    return;
                }
                int dx = e.getXOnScreen() - press.x;
                int dy = e.getYOnScreen() - press.y;
                int x = start.x;
                int y = start.y;
                int w = start.width;
                int hgt = start.height;
                if (dir[0] == -1) {
                    x = start.x + dx;
                    w = start.width - dx;
                } else if (dir[0] == 1) {
                    w = start.width + dx;
                }
                if (dir[1] == -1) {
                    y = start.y + dy;
                    hgt = start.height - dy;
                } else if (dir[1] == 1) {
                    hgt = start.height + dy;
                }
                if (w < frame.getMinimumSize().width || hgt < frame.getMinimumSize().height) {
                    return;
                }
                frame.setBounds(x, y, w, hgt);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int cx = e.getX() < margin ? -1 : (e.getX() > zone.getWidth() - margin ? 1 : 0);
                int cy = e.getY() < margin ? -1 : (e.getY() > zone.getHeight() - margin ? 1 : 0);
                if (cx == 0 && cy == 0) {
                    zone.setCursor(Cursor.getDefaultCursor());
                } else if (cx != 0 && cy != 0) {
                    zone.setCursor(Cursor.getPredefinedCursor(
                            cx > 0 ? Cursor.SE_RESIZE_CURSOR : Cursor.NW_RESIZE_CURSOR));
                } else if (cx != 0) {
                    zone.setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                } else {
                    zone.setCursor(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR));
                }
            }
        };
        zone.addMouseListener(h);
        zone.addMouseMotionListener(h);
    }

    /** 放在 BorderLayout.EAST/WEST 的按钮条：按钮保持自身尺寸并竖直居中。 */
    static JPanel bar(Component... items) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS));
        p.add(Box.createVerticalGlue());
        JPanel r = row();
        for (Component c : items) {
            r.add(c);
        }
        p.add(r);
        p.add(Box.createVerticalGlue());
        return p;
    }

    /* ============================ 圆角卡片 ============================ */

    static class UCard extends JPanel {
        private final Color bg;
        private final boolean grow;
        private int radius = T.CARD_RADIUS;

        UCard() {
            this(T.PANEL, false);
        }

        UCard(Color bg, boolean grow) {
            this.bg = bg;
            this.grow = grow;
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setLayout(new BorderLayout());
            setBorder(new EmptyBorder(18, 20, 18, 20));
        }

        UCard radius(int r) {
            radius = r;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, bg, 0, 0, getWidth(), getHeight(), radius);
            g2.dispose();
            super.paintComponent(g);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, grow ? Integer.MAX_VALUE : p.height);
        }
    }

    /* ============================ 按钮 ============================ */

    static final class UButton extends JComponent {
        enum Kind { PRIMARY, SOFT, GHOST, TEXT, DANGER }

        private String text;
        private final Kind kind;
        private boolean hover;
        private boolean pressed;
        private Runnable action;
        private int radius = 8;

        UButton(String text, Kind kind) {
            this.text = text;
            this.kind = kind;
            setAlignmentX(Component.LEFT_ALIGNMENT);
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
                    if (hover && action != null && isEnabled()) {
                        action.run();
                    }
                }
            });
        }

        UButton radius(int r) {
            radius = r;
            return this;
        }

        UButton onClick(Runnable r) {
            action = r;
            return this;
        }

        void setText(String t) {
            text = t;
            revalidate();
            repaint();
        }

        String label() {
            return text;
        }

        @Override
        public void setEnabled(boolean en) {
            super.setEnabled(en);
            setCursor(en ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    : Cursor.getDefaultCursor());
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            Font f = T.f(kind == Kind.TEXT ? 12.5f : 13f);
            int w = getFontMetrics(f).stringWidth(text) + (kind == Kind.TEXT ? 12 : 32);
            int h = kind == Kind.TEXT ? 28 : 34;
            return new Dimension(w, h);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            int w = getWidth();
            int h = getHeight();
            Color fillColor = null;
            Color textColor;
            switch (kind) {
                case PRIMARY:
                    fillColor = hover ? T.ACCENT_DARK : T.ACCENT;
                    textColor = Color.WHITE;
                    break;
                case SOFT:
                    fillColor = hover ? new Color(0xD9E8FF) : T.ACCENT_SOFT;
                    textColor = T.ACCENT;
                    break;
                case DANGER:
                    fillColor = hover ? new Color(0xFDECEA) : new Color(0xFFF4F3);
                    textColor = T.DANGER;
                    break;
                case TEXT:
                    textColor = hover ? T.ACCENT_DARK : T.ACCENT;
                    break;
                default:
                    fillColor = hover ? new Color(0xF2F7FC) : Color.WHITE;
                    textColor = T.TEXT;
                    break;
            }
            if (!isEnabled()) {
                fillColor = new Color(0xF2F4F6);
                textColor = T.TEXT_MUTE;
            }
            if (fillColor != null) {
                fill(g2, pressed && kind == Kind.PRIMARY ? T.ACCENT_DARK : fillColor, 0, 0, w, h, radius);
            }
            if (kind == Kind.GHOST || kind == Kind.DANGER || kind == Kind.SOFT) {
                border(g2, kind == Kind.DANGER ? new Color(0xF3C6C1) : T.STROKE, 0, 0, w, h, radius);
            }
            Font f = T.f(kind == Kind.TEXT ? 12.5f : 13f);
            FontMetrics fm = g2.getFontMetrics(f);
            drawText(g2, text, f, textColor, (w - fm.stringWidth(text)) / 2,
                    (h + fm.getAscent() - fm.getDescent()) / 2);
            g2.dispose();
        }
    }

    /* ============================ 开关 ============================ */

    static final class USwitch extends JComponent {
        private boolean on;
        private Runnable onChange;

        USwitch(boolean init) {
            on = init;
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(38, 20));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (!isEnabled()) {
                        return;
                    }
                    on = !on;
                    repaint();
                    if (onChange != null) {
                        onChange.run();
                    }
                }
            });
        }

        USwitch onChange(Runnable r) {
            onChange = r;
            return this;
        }

        boolean isOn() {
            return on;
        }

        void setOn(boolean v) {
            if (on != v) {
                on = v;
                repaint();
            }
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            int w = getWidth();
            int h = getHeight();
            Color track = on ? T.ACCENT : new Color(0xDFE3E8);
            if (!isEnabled()) {
                track = new Color(0xE9ECEF);
            }
            fill(g2, track, 0, 0, w, h, h / 2);
            int knob = h - 4;
            int x = on ? w - knob - 2 : 2;
            fill(g2, Color.WHITE, x, 2, knob, knob, knob / 2);
            g2.dispose();
        }
    }

    /* ============================ 输入框 ============================ */

    static final class UField extends JTextField {
        private final String placeholder;

        UField(String placeholder, int width) {
            super();
            this.placeholder = placeholder;
            setOpaque(false);
            setFont(T.f(13f));
            setForeground(T.TEXT);
            setCaretColor(T.ACCENT);
            setSelectionColor(T.ACCENT_SOFT);
            setBorder(new EmptyBorder(8, 12, 8, 12));
            setPreferredSize(new Dimension(width, 34));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, Color.WHITE, 0, 0, getWidth(), getHeight(), 8);
            border(g2, hasFocus() ? T.ACCENT : T.STROKE, 0, 0, getWidth(), getHeight(), 8);
            g2.dispose();
            super.paintComponent(g);
            if (getText().isEmpty() && placeholder != null) {
                Graphics2D g3 = (Graphics2D) g.create();
                aa(g3);
                Font f = T.f(13f);
                FontMetrics fm = g3.getFontMetrics(f);
                drawText(g3, placeholder, f, T.TEXT_MUTE, 12,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                g3.dispose();
            }
            setBackground(new Color(0, 0, 0, 0));
        }
    }

    /* ============================ 分段控件 ============================ */

    static final class USegmented extends JComponent {
        private final String[] labels;
        private int selected;
        private Runnable onChange;

        USegmented(String[] labels, int initial) {
            this.labels = labels;
            this.selected = initial;
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    int idx = e.getX() * labels.length / Math.max(1, getWidth());
                    setSelected(Math.max(0, Math.min(labels.length - 1, idx)));
                }
            });
        }

        USegmented onChange(Runnable r) {
            onChange = r;
            return this;
        }

        int selected() {
            return selected;
        }

        void setSelected(int idx) {
            if (idx == selected) {
                return;
            }
            selected = idx;
            repaint();
            if (onChange != null) {
                onChange.run();
            }
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(Math.max(150, 76 * labels.length), 32);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, new Color(0xF2F5F8), 0, 0, getWidth(), getHeight(), 8);
            int pad = 3;
            int segW = (getWidth() - pad * 2) / labels.length;
            for (int i = 0; i < labels.length; i++) {
                int x = pad + i * segW;
                if (i == selected) {
                    fill(g2, Color.WHITE, x, pad, segW, getHeight() - pad * 2, 6);
                }
                Font f = i == selected ? T.b(12.5f) : T.f(12.5f);
                FontMetrics fm = g2.getFontMetrics(f);
                drawText(g2, labels[i], f, i == selected ? T.TEXT : T.TEXT_SUB,
                        x + (segW - fm.stringWidth(labels[i])) / 2,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            }
            g2.dispose();
        }
    }

    /* ============================ 复选框 ============================ */

    static final class UCheck extends JComponent {
        private final String text;
        private boolean checked;
        private Runnable onChange;

        UCheck(String text, boolean init) {
            this.text = text;
            this.checked = init;
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    checked = !checked;
                    repaint();
                    if (onChange != null) {
                        onChange.run();
                    }
                }
            });
        }

        UCheck onChange(Runnable r) {
            onChange = r;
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
            return new Dimension(getFontMetrics(T.f(12.5f)).stringWidth(text) + 28, 22);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            int s = 16;
            int y = (getHeight() - s) / 2;
            if (checked) {
                fill(g2, T.ACCENT, 0, y, s, s, 4);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawLine(4, y + 8, 7, y + 11);
                g2.drawLine(7, y + 11, 12, y + 5);
            } else {
                fill(g2, Color.WHITE, 0, y, s, s, 4);
                border(g2, new Color(0xCFD6DE), 0, y, s, s, 4);
            }
            Font f = T.f(12.5f);
            FontMetrics fm = g2.getFontMetrics(f);
            drawText(g2, text, f, T.TEXT_SUB, s + 8, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            g2.dispose();
        }
    }

    /* ============================ 设备头像 ============================ */

    static final class UAvatar extends JComponent {
        private final String label;
        private final Color color;

        UAvatar(String label, Color color) {
            this.label = label;
            this.color = color;
            setPreferredSize(new Dimension(32, 32));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, color, 0, 0, getWidth(), getHeight(), 8);
            if (label != null && !label.isEmpty()) {
                Font f = T.b(14f);
                FontMetrics fm = g2.getFontMetrics(f);
                g2.setFont(f);
                g2.setColor(Color.WHITE);
                g2.drawString(label.substring(0, 1),
                        (getWidth() - fm.stringWidth(label.substring(0, 1))) / 2,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            }
            g2.dispose();
        }
    }

    /* ============================ 画面 ============================ */

    static final class VideoPanel extends JPanel {
        private BufferedImage image;
        private String hint = "等待画面…";

        VideoPanel() {
            setOpaque(false);
        }

        void setImage(BufferedImage img) {
            image = img;
            repaint();
        }

        BufferedImage image() {
            return image;
        }

        void setHint(String s) {
            hint = s;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, T.VIDEO_BG, 0, 0, getWidth(), getHeight(), 10);
            if (image != null) {
                int iw = image.getWidth();
                int ih = image.getHeight();
                double scale = Math.min((getWidth() - 16d) / iw, (getHeight() - 16d) / ih);
                int w = (int) Math.round(iw * scale);
                int h = (int) Math.round(ih * scale);
                int x = (getWidth() - w) / 2;
                int y = (getHeight() - h) / 2;
                g2.drawImage(image, x, y, w, h, null);
            } else {
                Font f = T.f(13f);
                FontMetrics fm = g2.getFontMetrics(f);
                drawText(g2, hint, f, new Color(0xC9D3DE),
                        (getWidth() - fm.stringWidth(hint)) / 2,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            }
            g2.dispose();
        }

        int[] toRemote(int x, int y, int rw, int rh) {
            if (image == null || rw <= 0 || rh <= 0) {
                return new int[]{0, 0};
            }
            double scale = Math.min((getWidth() - 16d) / image.getWidth(),
                    (getHeight() - 16d) / image.getHeight());
            int w = (int) Math.round(image.getWidth() * scale);
            int h = (int) Math.round(image.getHeight() * scale);
            int ox = (getWidth() - w) / 2;
            int oy = (getHeight() - h) / 2;
            int rx = (int) Math.round((x - ox) * rw / (double) w);
            int ry = (int) Math.round((y - oy) * rh / (double) h);
            return new int[]{Math.max(0, Math.min(rw - 1, rx)), Math.max(0, Math.min(rh - 1, ry))};
        }
    }

    /* ============================ 标题栏 ============================ */

    static final class TitleBar extends JPanel {
        private final JFrame frame;
        private Point dragOffset;

        TitleBar(final JFrame frame) {
            this.frame = frame;
            setLayout(new BorderLayout());
            setOpaque(false);
            setPreferredSize(new Dimension(0, T.TITLEBAR));

            JPanel left = row();
            left.setAlignmentX(Component.LEFT_ALIGNMENT);
            left.setBorder(new EmptyBorder(0, 22, 0, 0));
            Logo logo = new Logo();
            left.add(logo);
            left.add(hgap(10));
            left.add(lbl("VANTA 远程桌面", 14f, T.TEXT, true));
            left.add(hgap(8));
            left.add(lbl("v" + VantaPc.VERSION, 11f, T.TEXT_SUB, false));
            add(vcenter(left), BorderLayout.WEST);

            JPanel right = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0));
            right.setOpaque(false);
            final WinButton min = new WinButton(WinButton.Kind.MIN);
            min.onClick(() -> frame.setState(JFrame.ICONIFIED));
            final WinButton max = new WinButton(WinButton.Kind.MAX);
            max.onClick(() -> {
                if (frame.getExtendedState() == JFrame.MAXIMIZED_BOTH) {
                    frame.setExtendedState(JFrame.NORMAL);
                } else {
                    frame.setExtendedState(JFrame.MAXIMIZED_BOTH);
                }
            });
            WinButton close = new WinButton(WinButton.Kind.CLOSE);
            close.onClick(() -> frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING)));
            right.add(min);
            right.add(max);
            right.add(close);
            add(right, BorderLayout.EAST);

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    dragOffset = e.getPoint();
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        max.onClick(null);
                    }
                }
            });
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if (dragOffset != null && frame.getExtendedState() != JFrame.MAXIMIZED_BOTH) {
                        Point p = e.getLocationOnScreen();
                        frame.setLocation(p.x - dragOffset.x, p.y - dragOffset.y);
                    }
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            g2.setColor(T.TITLE_BG);
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setColor(T.STROKE);
            g2.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
            g2.dispose();
        }
    }

    /** 左上角小徽标。 */
    static final class Logo extends JComponent {
        Logo() {
            setPreferredSize(new Dimension(24, 24));
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, T.ACCENT, 0, 0, getWidth(), getHeight(), 7);
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawLine(6, 12, 18, 12);
            g2.drawLine(12, 6, 12, 18);
            g2.dispose();
        }
    }

    static final class WinButton extends JComponent {
        enum Kind { MIN, MAX, CLOSE }

        private final Kind kind;
        private boolean hover;
        private Runnable action;

        WinButton(Kind kind) {
            this.kind = kind;
            setPreferredSize(new Dimension(44, T.TITLEBAR));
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
                    if (hover && action != null) {
                        action.run();
                    }
                }
            });
        }

        void onClick(Runnable r) {
            action = r;
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            if (hover) {
                g2.setColor(kind == Kind.CLOSE ? new Color(0xE81123) : new Color(0xE1E8EF));
                g2.fillRect(0, 0, getWidth(), getHeight());
            }
            g2.setColor(kind == Kind.CLOSE && hover ? Color.WHITE : new Color(0x404952));
            g2.setStroke(new BasicStroke(1.2f));
            int cx = getWidth() / 2;
            int cy = getHeight() / 2;
            if (kind == Kind.MIN) {
                g2.drawLine(cx - 5, cy + 4, cx + 5, cy + 4);
            } else if (kind == Kind.MAX) {
                g2.drawRect(cx - 5, cy - 5, 10, 10);
            } else {
                g2.drawLine(cx - 5, cy - 5, cx + 5, cy + 5);
                g2.drawLine(cx + 5, cy - 5, cx - 5, cy + 5);
            }
            g2.dispose();
        }
    }

    /* ============================ 侧栏 ============================ */

    static final class Sidebar extends JPanel {
        interface Pick {
            void onPick(int index);
        }

        static final String[] GROUP_1 = {"全部设备"};
        static final String[] GROUP_2 = {"开始协助", "收藏设备"};
        static final String[] GROUP_3 = {"设置"};

        private int active;
        private int hoverIndex = -1;
        private final List<int[]> geometry = new ArrayList<>();
        private final Pick pick;

        Sidebar(Pick pick) {
            this.pick = pick;
            setPreferredSize(new Dimension(T.SIDEBAR, 0));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    int hit = hitTest(e.getPoint());
                    if (hit != hoverIndex) {
                        hoverIndex = hit;
                        repaint();
                    }
                }
            });
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseExited(MouseEvent e) {
                    hoverIndex = -1;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    int hit = hitTest(e.getPoint());
                    if (hit >= 0) {
                        pick.onPick(hit);
                    }
                }
            });
        }

        void setActive(int index) {
            active = index;
            repaint();
        }

        private int hitTest(Point p) {
            for (int i = 0; i < geometry.size(); i++) {
                int[] g = geometry.get(i);
                if (p.y >= g[0] && p.y < g[0] + g[1] && p.x >= 12 && p.x <= T.SIDEBAR - 12) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            g2.setColor(T.SIDE_BG);
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setColor(T.DIVIDER);
            g2.drawLine(getWidth() - 1, 0, getWidth() - 1, getHeight());

            geometry.clear();
            int y = 14;
            y = group(g2, "我的设备", GROUP_1, y, 0);
            y += 10;
            y = group(g2, "远程协助", GROUP_2, y, 1);
            y += 10;
            y = group(g2, "更多", GROUP_3, y, 3);
            g2.dispose();
        }

        private int group(Graphics2D g2, String title, String[] items, int y, int base) {
            Font gf = T.f(11f);
            drawText(g2, title, gf, T.TEXT_SUB, 22, y + 14);
            y += 24;
            for (int i = 0; i < items.length; i++) {
                int idx = base + i;
                boolean sel = idx == active;
                boolean hov = idx == hoverIndex;
                if (sel) {
                    fill(g2, T.SIDE_SEL, 12, y, T.SIDEBAR - 24, T.ROW - 4, 8);
                } else if (hov) {
                    fill(g2, new Color(0xE9EEF2), 12, y, T.SIDEBAR - 24, T.ROW - 4, 8);
                }
                g2.setColor(sel ? T.ACCENT : T.TEXT_SUB);
                g2.setStroke(new BasicStroke(1.4f));
                drawIcon(g2, idx, 44, y + (T.ROW - 4) / 2 - 6);
                Font f = sel ? T.b(13f) : T.f(13f);
                drawText(g2, items[i], f, sel ? T.ACCENT : T.TEXT, 72, y + (T.ROW - 4) / 2 + 5);
                geometry.add(new int[]{y, T.ROW - 4});
                y += T.ROW;
            }
            return y;
        }

        private void drawIcon(Graphics2D g2, int idx, int x, int y) {
            switch (idx) {
                case 0:
                    g2.drawRect(x, y + 2, 12, 9);
                    g2.drawLine(x + 4, y + 14, x + 8, y + 14);
                    break;
                case 1:
                    g2.drawRoundRect(x, y + 1, 12, 12, 4, 4);
                    g2.drawLine(x + 6, y + 4, x + 6, y + 10);
                    g2.drawLine(x + 3, y + 7, x + 9, y + 7);
                    break;
                case 2:
                    int[] xs = {x + 6, x + 7, x + 11, x + 8, x + 9, x + 6, x + 3, x + 4, x + 1, x + 5};
                    int[] ys = {y + 1, y + 5, y + 5, y + 8, y + 13, y + 10, y + 13, y + 8, y + 5, y + 5};
                    g2.drawPolygon(xs, ys, 10);
                    break;
                default:
                    g2.drawOval(x + 1, y + 1, 11, 11);
                    g2.drawLine(x + 6, y + 4, x + 6, y + 9);
                    g2.drawLine(x + 6, y + 9, x + 9, y + 9);
                    break;
            }
        }
    }

    /* ============================ 主壳 ============================ */

    static final class UuShell extends JPanel {
        private final VantaPc.Session session = new VantaPc.Session();
        private final CardLayout cards = new CardLayout();
        private final JPanel deck = new JPanel(cards);
        private final Sidebar sidebar;
        private final JFrame frame;

        private final DevicesPage devicesPage = new DevicesPage(session);
        private final AssistPage assistPage = new AssistPage(session);
        private final FavPage favPage = new FavPage(session);
        private final SettingsPage settingsPage = new SettingsPage(session);
        private final FilesPage filesPage = new FilesPage(session);
        private final SessionPage sessionPage = new SessionPage(session);

        UuShell(JFrame frame) {
            this.frame = frame;
            setLayout(new BorderLayout());
            setBackground(T.BG);

            sidebar = new Sidebar(this::show);
            JPanel west = new JPanel(new BorderLayout());
            west.setOpaque(false);
            west.add(sidebar, BorderLayout.CENTER);
            add(west, BorderLayout.WEST);

            deck.setOpaque(false);
            deck.setBackground(T.BG);
            deck.add(devicesPage, "devices");
            deck.add(assistPage, "assist");
            deck.add(favPage, "fav");
            deck.add(settingsPage, "settings");
            deck.add(filesPage, "files");
            deck.add(sessionPage, "session");
            add(deck, BorderLayout.CENTER);

            session.setListener(new VantaPc.Session.Listener() {
                @Override
                public void onConnected(String dev, int w, int h) {
                    assistPage.onConnected(dev, w, h);
                    sessionPage.onConnected(dev, w, h);
                    show(4);
                }

                @Override
                public void onClosed(String reason) {
                    assistPage.onClosed(reason);
                    sessionPage.onClosed(reason);
                    filesPage.onClosed();
                }

                @Override
                public void onJpeg(BufferedImage img) {
                    sessionPage.onJpeg(img);
                }

                @Override
                public void onStats(int fps, int kbps) {
                    sessionPage.onStats(fps, kbps);
                }

                @Override
                public void onLog(String msg) {
                    assistPage.log(msg);
                    sessionPage.log(msg);
                    filesPage.log(msg);
                    settingsPage.log(msg);
                }

                @Override
                public void onFileList(String path, List<String[]> rows) {
                    filesPage.onFileList(path, rows);
                }

                @Override
                public void onPullBegin(String name, long size) {
                    filesPage.onPullBegin(name, size);
                }

                @Override
                public void onPullChunk(byte[] data) {
                    filesPage.onPullChunk(data);
                }

                @Override
                public void onPullEnd() {
                    filesPage.onPullEnd();
                }

                @Override
                public void onPullError(String msg) {
                    filesPage.onPullError(msg);
                }

                @Override
                public void onClip(String text) {
                    filesPage.onClip(text);
                }
            });
            show(1);
        }

        void show(int index) {
            switch (index) {
                case 0:
                    devicesPage.refresh();
                    cards.show(deck, "devices");
                    break;
                case 2:
                    favPage.refresh();
                    cards.show(deck, "fav");
                    break;
                case 3:
                    cards.show(deck, "settings");
                    break;
                case 4:
                    cards.show(deck, "session");
                    break;
                case 5:
                    cards.show(deck, "files");
                    break;
                default:
                    cards.show(deck, "assist");
                    index = 1;
                    break;
            }
            sidebar.setActive(index);
        }

        void openFiles() {
            filesPage.refresh();
            cards.show(deck, "files");
        }

        void autoConnect(String host, String port, String pin, String relayDevice) {
            assistPage.autoConnect(host, port, pin, relayDevice);
        }

        String assistRelayHost() {
            return assistPage.hostText();
        }

        int assistRelayPort() {
            try {
                return Integer.parseInt(assistPage.portText());
            } catch (Exception e) {
                return 9000;
            }
        }

        boolean assistRelayTls() {
            return assistPage.tlsChecked();
        }

        void shutdown() {
            session.disconnect("退出");
            session.shutdownHost();
        }
    }

    /* ============================ 页面基类 ============================ */

    abstract static class Page extends JPanel {
        Page() {
            setLayout(new BorderLayout(0, 14));
            setBackground(T.BG);
            setBorder(new EmptyBorder(20, 40, 20, 40));
        }

        JPanel head(String title, Component right) {
            JPanel p = new JPanel(new BorderLayout());
            p.setOpaque(false);
            p.add(lbl(title, 18f, T.TEXT, true), BorderLayout.WEST);
            if (right != null) {
                p.add(bar(right), BorderLayout.EAST);
            }
            return p;
        }

        static JScrollPane scroll(JComponent view) {
            JScrollPane sp = new JScrollPane(view);
            sp.setOpaque(false);
            sp.getViewport().setOpaque(false);
            sp.setBorder(null);
            sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            sp.getVerticalScrollBar().setUnitIncrement(18);
            return sp;
        }

        static String ago(long at) {
            long d = System.currentTimeMillis() - at;
            if (d < 60000) {
                return "刚刚";
            }
            if (d < 3600000) {
                return (d / 60000) + " 分钟前";
            }
            if (d < 86400000) {
                return (d / 3600000) + " 小时前";
            }
            return (d / 86400000) + " 天前";
        }
    }

    /* ============================ 全部设备 ============================ */

    /* ============================ 全部设备 ============================ */

    /** 密码输入框：跟 UField 同样式，但字符打码 */
    static final class UPassField extends javax.swing.JPasswordField {
        UPassField(String placeholder, int width) {
            setToolTipText(placeholder);
            setFont(T.f(13f));
            setForeground(T.TEXT);
            setCaretColor(T.ACCENT);
            setBackground(Color.WHITE);
            setBorder(javax.swing.BorderFactory.createCompoundBorder(
                    javax.swing.BorderFactory.createLineBorder(T.STROKE, 1, true),
                    new EmptyBorder(8, 12, 8, 12)));
            setPreferredSize(new Dimension(width, 34));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }
    }

    static final class DevicesPage extends Page {
        private final VantaPc.Session session;
        private final JPanel acctHolder = new VBox();
        private final JPanel acctList = new VBox();
        private final JLabel acctStatus = lbl("", 12f, T.TEXT_SUB, false);
        private final UField userField = new UField("用户名", 150);
        private final UPassField passField = new UPassField("密码", 150);
        private final JPanel list = new VBox();
        private final JLabel empty = lbl("暂无设备记录 · 用「开始协助」连一次就会出现在这里", 12.5f,
                T.TEXT_SUB, false);
        private String lastDeviceKey = "";

        DevicesPage(final VantaPc.Session session) {
            this.session = session;
            AccountStore.load();
            add(head("我的设备", new UButton("刷新", UButton.Kind.GHOST).onClick(() -> {
                refresh();
                refreshAccount();
            })), BorderLayout.NORTH);

            JPanel body = new VBox();
            body.setOpaque(false);

            UCard acct = new UCard();
            acct.setLayout(new javax.swing.BoxLayout(acct, javax.swing.BoxLayout.Y_AXIS));
            acct.add(lbl("账号", 13.5f, T.TEXT, true));
            acct.add(gap(8));
            acct.add(acctHolder);
            acct.add(gap(6));
            acct.add(acctStatus);
            body.add(acct);
            body.add(gap(14));

            body.add(lbl("账号设备", 12f, T.TEXT_SUB, false));
            body.add(gap(6));
            acctList.setOpaque(false);
            body.add(acctList);
            body.add(gap(14));

            body.add(lbl("最近连接", 12f, T.TEXT_SUB, false));
            body.add(gap(6));
            body.add(empty);
            list.setOpaque(false);
            body.add(list);

            add(scroll(body), BorderLayout.CENTER);
            refresh();
            refreshAccount();
        }

        /* ---------------- 账号区 ---------------- */

        void refreshAccount() {
            SwingUtilities.invokeLater(() -> {
                acctHolder.removeAll();
                if (AccountStore.loggedIn()) {
                    JPanel info = row();
                    info.add(lbl(AccountStore.username, 14f, T.TEXT, true));
                    info.add(hgap(10));
                    info.add(lbl("uid " + AccountStore.uid + " · 剩余 " + AccountStore.remainDays() + " 天",
                            11.5f, T.TEXT_SUB, false));
                    info.add(hgap(14));
                    info.add(new UButton("刷新设备", UButton.Kind.TEXT).onClick(this::loadDevices));
                    info.add(hgap(6));
                    info.add(new UButton("退出登录", UButton.Kind.TEXT).onClick(() -> {
                        AccountStore.clearLogin();
                        acctList.removeAll();
                        acctList.revalidate();
                        acctList.repaint();
                        setAcctStatus("已退出登录", T.TEXT_SUB);
                        refreshAccount();
                    }));
                    acctHolder.add(info);
                    loadDevices();
                } else {
                    JPanel form = row();
                    form.add(userField);
                    form.add(hgap(10));
                    form.add(passField);
                    form.add(hgap(10));
                    form.add(new UButton("登录", UButton.Kind.PRIMARY).onClick(() -> doLogin(false)));
                    form.add(hgap(8));
                    form.add(new UButton("注册", UButton.Kind.SOFT).onClick(() -> doLogin(true)));
                    acctHolder.add(form);
                }
                acctHolder.revalidate();
                acctHolder.repaint();
            });
        }

        private void setAcctStatus(String text, Color color) {
            acctStatus.setText(text);
            acctStatus.setForeground(color);
        }

        private void doLogin(final boolean register) {
            final String user = userField.getText().trim();
            final String pass = new String(passField.getPassword());
            if (user.isEmpty()) {
                setAcctStatus("请填用户名", T.DANGER);
                return;
            }
            if (pass.length() < 6) {
                setAcctStatus("密码至少 6 位", T.DANGER);
                return;
            }
            setAcctStatus(register ? "注册中…" : "登录中…", T.TEXT_SUB);
            new Thread(() -> {
                try {
                    Map<String, Object> m = register
                            ? AccountApi.register(user, pass)
                            : AccountApi.login(user, pass);
                    String token = MiniJson.str(m, "token");
                    if (token == null || token.isEmpty()) {
                        throw new AccountApi.ApiException("服务没有返回 token");
                    }
                    String uid = "";
                    Object uObj = m.get("user");
                    if (uObj instanceof Map) {
                        uid = MiniJson.str((Map<String, Object>) uObj, "uid");
                    }
                    if (uid == null || uid.isEmpty()) {
                        uid = MiniJson.str(m, "uid");
                    }
                    AccountStore.setLogin(token, uid, user);
                    SwingUtilities.invokeLater(() -> {
                        passField.setText("");
                        setAcctStatus((register ? "注册并登录成功：" : "登录成功：") + user, T.OK);
                        refreshAccount();
                    });
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(() -> setAcctStatus(msg(e), T.DANGER));
                }
            }, "acct-login").start();
        }

        private void loadDevices() {
            if (!AccountStore.loggedIn()) {
                return;
            }
            final String token = AccountStore.token;
            new Thread(() -> {
                try {
                    final List<AccountApi.Device> devices = AccountApi.devices(token);
                    SwingUtilities.invokeLater(() -> renderDevices(devices));
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(() -> setAcctStatus("拉取设备失败：" + msg(e), T.DANGER));
                }
            }, "acct-devices").start();
        }

        private void renderDevices(List<AccountApi.Device> devices) {
            acctList.removeAll();
            if (devices.isEmpty()) {
                acctList.add(lbl("这个账号还没有设备 · 在被控电脑上打开 VANTA 点「设为被控」", 12f,
                        T.TEXT_MUTE, false));
            }
            for (final AccountApi.Device d : devices) {
                acctList.add(acctRow(d));
            }
            acctList.revalidate();
            acctList.repaint();
        }

        private JPanel acctRow(final AccountApi.Device d) {
            JPanel r = new ListRow();
            r.setLayout(new BorderLayout());
            r.setBorder(new EmptyBorder(0, 4, 0, 4));
            r.setPreferredSize(new Dimension(100, 60));

            JPanel left = row();
            String name = d.name.isEmpty() ? d.deviceId : d.name;
            left.add(new UAvatar(name, d.online ? T.ACCENT : T.TEXT_MUTE));
            left.add(hgap(14));
            JPanel col = new VBox();
            col.add(lbl(name, 13.5f, T.TEXT, true));
            col.add(gap(2));
            String sub = (d.online ? "在线" : "离线") + " · " + d.deviceId
                    + (d.verifyCode.isEmpty() ? "" : " · 验证码 " + d.verifyCode);
            col.add(lbl(sub, 11.5f, T.TEXT_SUB, false));
            left.add(col);
            r.add(left, BorderLayout.WEST);

            JPanel right = row();
            right.add(new UButton("连接", UButton.Kind.TEXT).onClick(() -> connectDevice(d)));
            right.add(hgap(6));
            right.add(new UButton("验证码", UButton.Kind.TEXT).onClick(
                    () -> setAcctStatus("验证码：" + d.verifyCode, T.TEXT_SUB)));
            r.add(bar(right), BorderLayout.EAST);
            return r;
        }

        /* ---------------- 连接：lookup 校验后走原来的连接流程 ---------------- */

        private void connectDevice(final AccountApi.Device d) {
            if (!AccountStore.loggedIn()) {
                setAcctStatus("请先登录", T.DANGER);
                return;
            }
            setAcctStatus("校验 " + (d.name.isEmpty() ? d.deviceId : d.name) + " …", T.TEXT_SUB);
            final String token = AccountStore.token;
            new Thread(() -> {
                String code = "";
                try {
                    AccountApi.lookup(token, d.deviceId, "");
                } catch (Exception e) {
                    SwingUtilities.invokeLater(() -> {
                        String v = javax.swing.JOptionPane.showInputDialog(this,
                                "校验失败：" + msg(e) + "\n请输入对方 6 位验证码：",
                                (d.verifyCode == null || d.verifyCode.isEmpty()) ? "验证码" : d.verifyCode);
                        if (v == null) {
                            setAcctStatus("已取消", T.TEXT_SUB);
                            return;
                        }
                        String c = v.replaceAll("\\D", "");
                        if (c.length() != 6) {
                            setAcctStatus("验证码要 6 位数字", T.DANGER);
                            return;
                        }
                        lookupThenConnect(d, c);
                    });
                    return;
                }
                SwingUtilities.invokeLater(() -> doConnect(d, ""));
            }, "acct-lookup").start();
        }

        private void lookupThenConnect(final AccountApi.Device d, final String code) {
            final String token = AccountStore.token;
            new Thread(() -> {
                try {
                    AccountApi.lookup(token, d.deviceId, code);
                    SwingUtilities.invokeLater(() -> doConnect(d, code));
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(() -> setAcctStatus("校验失败：" + msg(e), T.DANGER));
                }
            }, "acct-lookup2").start();
        }

        private void doConnect(final AccountApi.Device d, String code) {
            UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
            if (shell == null) {
                return;
            }
            String host = shell.assistRelayHost();
            if (host.isEmpty()) {
                host = AccountStore.relayHost;
            }
            if (host == null || host.isEmpty()) {
                setAcctStatus("还没配中继服务器：去「开始协助」里填一下中继地址", T.WARN);
                shell.show(1);
                return;
            }
            int port = shell.assistRelayPort();
            if (port <= 0 || port > 65535) {
                port = 9000;
            }
            boolean tls = shell.assistRelayTls();
            String pin = (code == null || code.isEmpty()) ? d.verifyCode : code;
            AccountStore.rememberRelay(host, port, tls);
            setAcctStatus("已校验，正在连接 " + (d.name.isEmpty() ? d.deviceId : d.name), T.OK);
            shell.autoConnect(host, String.valueOf(port), pin == null ? "" : pin, d.deviceId);
        }

        /* ---------------- 最近连接 ---------------- */

        void refresh() {
            SwingUtilities.invokeLater(() -> {
                list.removeAll();
                List<VantaPc.Session.Entry> all = new ArrayList<>(session.recent());
                boolean none = all.isEmpty();
                empty.setVisible(none);
                int i = 0;
                for (final VantaPc.Session.Entry e : all) {
                    list.add(deviceRow(e, i++ % 3));
                }
                list.revalidate();
                list.repaint();
            });
        }

        private JPanel deviceRow(final VantaPc.Session.Entry e, int tone) {
            final JPanel r = new ListRow();
            r.setLayout(new BorderLayout());
            r.setBorder(new EmptyBorder(0, 4, 0, 4));
            r.setPreferredSize(new Dimension(100, 60));
            JPanel left = row();
            String name = e.relay ? ("设备码 " + (e.deviceCode == null ? "••••" : e.deviceCode))
                    : (e.host == null ? "未知设备" : e.host);
            Color[] tones = {new Color(0x3384FF), new Color(0x4A9CFF), new Color(0x2F7BEF)};
            left.add(new UAvatar(name, tones[tone % tones.length]));
            left.add(hgap(14));
            JPanel col = new VBox();
            col.add(lbl(name, 13.5f, T.TEXT, true));
            col.add(gap(2));
            col.add(lbl((e.relay ? "公网中继" : "局域网") + " · " + ago(e.at), 11.5f, T.TEXT_SUB, false));
            left.add(col);
            r.add(left, BorderLayout.WEST);

            JPanel right = row();
            right.add(new UButton("连接", UButton.Kind.TEXT).onClick(() -> {
                int port = e.port > 0 ? e.port : (e.relay ? 9200 : 8899);
                session.connect(e.host, port, e.pin, e.relay, e.deviceCode, e.relay);
                UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, r);
                if (shell != null) {
                    shell.show(4);
                }
            }));
            right.add(hgap(6));
            right.add(new UButton("删除", UButton.Kind.TEXT).onClick(() -> {
                synchronized (session.recent()) {
                    session.recent().remove(e);
                }
                refresh();
            }));
            r.add(bar(right), BorderLayout.EAST);
            return r;
        }

        private static String msg(Exception e) {
            String m = e.getMessage();
            return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
        }
    }

    /* ============================ 开始协助 ============================ */

    static final class AssistPage extends Page {
        private final VantaPc.Session session;

        private final UField hostField = new UField("被控端 IP 或中继地址", 210);
        private final UField portField = new UField("8899", 76);
        private final UField pinField = new UField("验证码", 110);
        private final UField deviceField = new UField("设备码", 130);
        private final USegmented mode = new USegmented(new String[]{"局域网直连", "公网中继"}, 0);
        private final UCheck tls = new UCheck("使用 TLS 加密", true);
        private final UButton connectBtn = new UButton("连接", UButton.Kind.PRIMARY);

        private final UField listenPort = new UField("9200", 76);
        private final USwitch allowSwitch = new USwitch(false);
        private final JLabel idValue = lbl("------", 20f, T.TEXT, true);
        private final JLabel addrValue = lbl("未启动", 12f, T.TEXT_SUB, false);
        private final JLabel hostState = lbl("未启动被控服务", 12f, T.TEXT_SUB, false);
        private final JLabel status = lbl("未连接", 12f, T.TEXT_SUB, false);
        private final JTextArea logArea = new JTextArea(4, 20);
        private final JPanel recents = new VBox();

        AssistPage(final VantaPc.Session session) {
            this.session = session;
            add(head("远程协助", null), BorderLayout.NORTH);

            JPanel body = new VBox();
            body.setOpaque(false);

            UCard self = new UCard();
            self.setLayout(new BorderLayout(20, 0));
            JPanel selfLeft = new VBox();
            selfLeft.add(lbl("本设备 · 允许他人控制", 13.5f, T.TEXT, true));
            selfLeft.add(gap(10));
            JPanel idRow = row();
            idRow.add(lbl("本机识别码", 11.5f, T.TEXT_SUB, false));
            idRow.add(hgap(10));
            idRow.add(idValue);
            selfLeft.add(idRow);
            selfLeft.add(gap(6));
            addrValue.setFont(T.f(11.5f));
            selfLeft.add(addrValue);

            JPanel portRow = row();
            portRow.add(lbl("监听端口", 11.5f, T.TEXT_SUB, false));
            portRow.add(hgap(8));
            portRow.add(listenPort);
            portRow.add(hgap(14));
            portRow.add(lbl("允许他人远程协助", 12.5f, T.TEXT, false));
            portRow.add(hgap(8));
            portRow.add(allowSwitch);
            selfLeft.add(gap(10));
            selfLeft.add(portRow);
            selfLeft.add(gap(6));
            selfLeft.add(hostState);
            self.add(selfLeft, BorderLayout.WEST);

            JPanel selfRight = new VBox();
            UButton copyPin = new UButton("复制并分享", UButton.Kind.SOFT).onClick(() -> {
                String v = session.hostPin();
                if (v == null || v.isEmpty()) {
                    log("被控服务还没启动，没有可复制的识别码");
                    return;
                }
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(addrValue.getText() + " 识别码 " + v), null);
                log("已复制本机地址与识别码");
            });
            selfRight.add(copyPin);
            self.add(bar(selfRight), BorderLayout.EAST);

            allowSwitch.onChange(() -> {
                if (allowSwitch.isOn()) {
                    int port;
                    try {
                        port = Integer.parseInt(listenPort.getText().trim());
                    } catch (Exception ex) {
                        allowSwitch.setOn(false);
                        hostState.setText("端口不是数字");
                        hostState.setForeground(T.DANGER);
                        return;
                    }
                    session.startHost(port);
                } else {
                    session.stopHost();
                }
            });

            body.add(self);
            body.add(gap(14));

            UCard partner = new UCard();
            partner.setLayout(new javax.swing.BoxLayout(partner, javax.swing.BoxLayout.Y_AXIS));
            partner.add(lbl("远控伙伴设备", 13.5f, T.TEXT, true));
            partner.add(gap(4));
            partner.add(lbl("通过对方的地址、端口与识别码启动远程控制", 11.5f, T.TEXT_SUB, false));
            partner.add(gap(12));

            JPanel segRow = row();
            segRow.add(mode);
            partner.add(segRow);
            partner.add(gap(12));

            JPanel f1 = row();
            f1.add(field("伙伴的地址", hostField));
            f1.add(hgap(12));
            f1.add(field("端口", portField));
            f1.add(hgap(12));
            f1.add(field("识别码", pinField));
            f1.add(hgap(12));
            f1.add(field("设备码（中继）", deviceField));
            partner.add(f1);
            partner.add(gap(12));

            JPanel actions = row();
            actions.add(tls);
            actions.add(hgap(16));
            actions.add(connectBtn);
            actions.add(hgap(12));
            actions.add(status);
            partner.add(actions);
            partner.add(gap(14));

            JPanel recentHead = row();
            recentHead.add(lbl("最近连接", 12f, T.TEXT_SUB, false));
            UButton clear = new UButton("清空记录", UButton.Kind.TEXT).onClick(() -> {
                session.clearRecent();
                fillRecents();
            });
            JPanel recentRow = new FlowRow();
            recentRow.setLayout(new BorderLayout());
            recentRow.add(recentHead, BorderLayout.WEST);
            recentRow.add(bar(clear), BorderLayout.EAST);
            partner.add(recentRow);
            partner.add(gap(6));
            partner.add(recents);

            body.add(partner);
            body.add(gap(14));

            UCard logCard = new UCard();
            logCard.setLayout(new BorderLayout(0, 8));
            logCard.add(lbl("运行日志", 12f, T.TEXT_SUB, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(T.f(11f));
            logArea.setForeground(T.TEXT_SUB);
            logArea.setLineWrap(true);
            logCard.add(scroll(logArea), BorderLayout.CENTER);
            body.add(logCard);

            add(scroll(body), BorderLayout.CENTER);

            mode.onChange(() -> {
                boolean relay = mode.selected() == 1;
                deviceField.setEnabled(relay);
                hostField.repaint();
            });
            deviceField.setEnabled(false);

            connectBtn.onClick(this::doConnect);

            session.setHostState(msg -> SwingUtilities.invokeLater(() -> {
                hostState.setText(msg);
                hostState.setForeground(msg.startsWith("正在被控制") ? T.ACCENT : T.OK);
                if (session.hostPin() != null) {
                    idValue.setText(session.hostPin().isEmpty() ? "------" : session.hostPin());
                }
                addrValue.setText(localAddr());
            }));
            fillRecents();
        }

        private String localAddr() {
            if (!session.hostRunning()) {
                return "未启动 · 打开右侧开关后手机即可连接";
            }
            String ip = "127.0.0.1";
            try {
                java.net.InetAddress a = java.net.InetAddress.getLocalHost();
                ip = a.getHostAddress();
            } catch (Throwable ignored) {
                // 取不到就走回环
            }
            return "本机地址 " + ip + " : " + listenPort.getText().trim();
        }

        private JPanel field(String label, JComponent input) {
            JPanel p = new VBox();
            p.add(lbl(label, 11.5f, T.TEXT_SUB, false));
            p.add(gap(6));
            p.add(input);
            return p;
        }

        void fillRecents() {
            SwingUtilities.invokeLater(() -> {
                recents.removeAll();
                List<VantaPc.Session.Entry> all = new ArrayList<>(session.recent());
                if (all.isEmpty()) {
                    recents.add(lbl("还没有记录", 11.5f, T.TEXT_MUTE, false));
                }
                for (final VantaPc.Session.Entry e : all) {
                    UButton chip = new UButton((e.relay ? "中继 " + e.deviceCode : e.host),
                            UButton.Kind.GHOST);
                    chip.radius(14);
                    chip.onClick(() -> {
                        hostField.setText(e.host);
                        pinField.setText(e.pin == null ? "" : e.pin);
                        if (e.relay) {
                            mode.setSelected(1);
                            deviceField.setText(e.deviceCode);
                        } else {
                            mode.setSelected(0);
                        }
                    });
                    recents.add(chip);
                    recents.add(gap(6));
                }
                recents.revalidate();
                recents.repaint();
            });
        }

        private void doConnect() {
            String host = hostField.getText().trim();
            if (host.isEmpty()) {
                status.setText("请先填被控端地址");
                status.setForeground(T.DANGER);
                return;
            }
            int port;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (Exception e) {
                status.setText("端口不是数字");
                status.setForeground(T.DANGER);
                return;
            }
            boolean relay = mode.selected() == 1;
            status.setText("连接中…");
            status.setForeground(T.TEXT_SUB);
            log("连接 " + host + ":" + port + (relay ? "（中继）" : "（局域网）"));
            session.connect(host, port, pinField.getText().trim(), relay,
                    deviceField.getText().trim(), tls.isChecked());
            if (relay) {
                AccountStore.rememberRelay(host, port, tls.isChecked());
            }
        }

        String hostText() {
            return hostField.getText().trim();
        }

        String portText() {
            return portField.getText().trim();
        }

        boolean tlsChecked() {
            return tls.isChecked();
        }

        void autoConnect(String host, String port, String pin, String relayDevice) {
            hostField.setText(host);
            if (port != null) {
                portField.setText(port);
            }
            pinField.setText(pin);
            if (relayDevice != null && !relayDevice.isEmpty()) {
                mode.setSelected(1);
                deviceField.setText(relayDevice);
            } else {
                mode.setSelected(0);
            }
            doConnect();
        }

        void onConnected(String dev, int w, int h) {
            status.setText("已连接 " + dev);
            status.setForeground(T.OK);
            connectBtn.setText("断开");
            UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
            if (shell != null) {
                shell.show(4);
            }
        }

        void onClosed(String reason) {
            status.setText(reason == null ? "已断开" : "已断开：" + reason);
            status.setForeground(T.WARN);
            connectBtn.setText("连接");
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }
    }

    static String now() {
        return new SimpleDateFormat("HH:mm:ss").format(new Date());
    }

    /* ============================ 收藏设备 ============================ */

    static final class FavPage extends Page {
        private final VantaPc.Session session;
        private final JPanel list = new VBox();
        private final JLabel empty = lbl("暂无收藏设备", 12.5f, T.TEXT_SUB, false);
        private final java.util.prefs.Preferences prefs =
                java.util.prefs.Preferences.userNodeForPackage(VantaPc.class);

        FavPage(final VantaPc.Session session) {
            this.session = session;
            add(head("收藏设备", new UButton("添加收藏设备", UButton.Kind.SOFT)
                    .onClick(this::addFavorite)), BorderLayout.NORTH);
            JPanel wrap = new VBox();
            wrap.setOpaque(false);
            wrap.add(empty);
            wrap.add(list);
            add(scroll(wrap), BorderLayout.CENTER);
            refresh();
        }

        private void addFavorite() {
            UField host = new UField("192.168.1.23", 200);
            UField port = new UField("8899", 80);
            UField pin = new UField("识别码", 120);
            JPanel p = new VBox();
            p.setBorder(new EmptyBorder(12, 12, 12, 12));
            p.setOpaque(true);
            p.setBackground(T.BG);
            p.add(lbl("添加收藏设备", 14f, T.TEXT, true));
            p.add(gap(10));
            p.add(lbl("地址", 11.5f, T.TEXT_SUB, false));
            p.add(gap(4));
            p.add(host);
            p.add(gap(8));
            p.add(lbl("端口", 11.5f, T.TEXT_SUB, false));
            p.add(gap(4));
            p.add(port);
            p.add(gap(8));
            p.add(lbl("识别码", 11.5f, T.TEXT_SUB, false));
            p.add(gap(4));
            p.add(pin);
            Object[] opts = {"保存", "取消"};
            int r = javax.swing.JOptionPane.showOptionDialog(this, p, "收藏设备",
                    javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.PLAIN_MESSAGE,
                    null, opts, opts[0]);
            if (r == 0 && !host.getText().trim().isEmpty()) {
                String key = host.getText().trim() + ":" + port.getText().trim();
                prefs.put("fav." + key, pin.getText().trim());
                refresh();
            }
        }

        void refresh() {
            SwingUtilities.invokeLater(() -> {
                list.removeAll();
                List<String> keys = new ArrayList<>();
                try {
                    for (String k : prefs.keys()) {
                        if (k.startsWith("fav.")) {
                            keys.add(k.substring(4));
                        }
                    }
                } catch (Throwable ignored) {
                    // 读不到就当作空
                }
                empty.setVisible(keys.isEmpty());
                for (final String key : keys) {
                    JPanel r = new FlowRow();
                    r.setLayout(new BorderLayout());
                    r.setBorder(new EmptyBorder(10, 6, 10, 6));
                    JPanel left = row();
                    left.add(new UAvatar(key, T.ACCENT));
                    left.add(hgap(14));
                    JPanel col = new VBox();
                    col.add(lbl(key, 13.5f, T.TEXT, true));
                    col.add(lbl("已收藏", 11.5f, T.TEXT_SUB, false));
                    left.add(col);
                    r.add(left, BorderLayout.WEST);
                    JPanel right = row();
                    right.add(new UButton("连接", UButton.Kind.TEXT).onClick(() -> {
                        int idx = key.lastIndexOf(':');
                        String h = key.substring(0, idx);
                        int p = Integer.parseInt(key.substring(idx + 1));
                        session.connect(h, p, prefs.get("fav." + key, ""), false, null, false);
                    }));
                    right.add(hgap(6));
                    right.add(new UButton("移除", UButton.Kind.TEXT).onClick(() -> {
                        prefs.remove("fav." + key);
                        refresh();
                    }));
                    r.add(bar(right), BorderLayout.EAST);
                    list.add(r);
                }
                list.revalidate();
                list.repaint();
            });
        }
    }

    /* ============================ 设置 ============================ */

    static final class SettingsPage extends Page {
        private final VantaPc.Session session;
        private final JLabel ffPath;
        private final JTextArea logArea = new JTextArea(8, 20);
        private final USegmented decoder;

        SettingsPage(final VantaPc.Session session) {
            this.session = session;
            add(head("设置", null), BorderLayout.NORTH);

            JPanel body = new VBox();
            body.setOpaque(false);

            UCard decode = new UCard();
            decode.setLayout(new javax.swing.BoxLayout(decode, javax.swing.BoxLayout.Y_AXIS));
            decode.add(lbl("画面解码", 13.5f, T.TEXT, true));
            decode.add(gap(4));
            decode.add(lbl("有 ffmpeg 时用 H.264/H.265（省带宽、帧率高），没有就走 JPEG 直传", 11.5f,
                    T.TEXT_SUB, false));
            decode.add(gap(12));
            decoder = new USegmented(new String[]{"自动", "ffmpeg", "JPEG"},
                    "jpeg".equals(session.decodeMode()) ? 2
                            : ("ffmpeg".equals(session.decodeMode()) ? 1 : 0));
            decoder.onChange(() -> session.setDecodeMode(decoder.selected() == 2 ? "jpeg"
                    : (decoder.selected() == 1 ? "ffmpeg" : "auto")));
            JPanel segRow = row();
            segRow.add(decoder);
            decode.add(segRow);
            decode.add(gap(12));
            ffPath = lbl(session.ffmpegPath() == null ? "未找到 ffmpeg" : "ffmpeg：" + session.ffmpegPath(),
                    11.5f, session.ffmpegPath() == null ? T.WARN : T.TEXT_SUB, false);
            decode.add(ffPath);
            decode.add(gap(10));
            JPanel rf = row();
            rf.add(new UButton("重新查找 ffmpeg", UButton.Kind.GHOST).onClick(() -> {
                session.rescanFfmpeg();
                ffPath.setText(session.ffmpegPath() == null ? "未找到 ffmpeg"
                        : "ffmpeg：" + session.ffmpegPath());
                ffPath.setForeground(session.ffmpegPath() == null ? T.WARN : T.TEXT_SUB);
            }));
            decode.add(rf);
            body.add(decode);
            body.add(gap(14));

            UCard logCard = new UCard();
            logCard.setLayout(new BorderLayout(0, 8));
            logCard.add(lbl("运行日志", 12f, T.TEXT_SUB, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(T.f(11f));
            logArea.setForeground(T.TEXT_SUB);
            logArea.setLineWrap(true);
            logCard.add(scroll(logArea), BorderLayout.CENTER);
            body.add(logCard);

            add(scroll(body), BorderLayout.CENTER);
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }
    }

    /* ============================ 文件 ============================ */

    static final class FilesPage extends Page {
        private final VantaPc.Session session;
        private String currentPath = "";
        private final JPanel list = new VBox();
        private final JLabel pathLabel = lbl("/", 12f, T.ACCENT, false);
        private final JLabel pullStatus = lbl("未连接", 11.5f, T.TEXT_SUB, false);
        private final JTextArea logArea = new JTextArea(5, 20);
        private final UField clipField = new UField("要写入被控端的文字", 200);

        FilesPage(final VantaPc.Session session) {
            this.session = session;
            add(head("文件传输", new UButton("返回远程控制", UButton.Kind.GHOST).onClick(() -> {
                UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
                if (shell != null) {
                    shell.show(4);
                }
            })), BorderLayout.NORTH);

            JPanel body = new JPanel(new BorderLayout(14, 0));
            body.setOpaque(false);

            UCard browse = new UCard();
            browse.setLayout(new BorderLayout(0, 8));
            JPanel bh = row();
            bh.add(new UButton("‹ 返回上级", UButton.Kind.TEXT)
                    .onClick(() -> session.listFiles(parentOf(currentPath))));
            bh.add(hgap(10));
            bh.add(pathLabel);
            browse.add(bh, BorderLayout.NORTH);
            list.setOpaque(false);
            browse.add(scroll(list), BorderLayout.CENTER);
            body.add(browse, BorderLayout.CENTER);

            JPanel side = new VBox();
            side.setPreferredSize(new Dimension(300, 0));

            UCard push = new UCard();
            push.setLayout(new javax.swing.BoxLayout(push, javax.swing.BoxLayout.Y_AXIS));
            push.add(lbl("发送到被控端", 13f, T.TEXT, true));
            push.add(gap(10));
            DropBox drop = new DropBox();
            drop.setPreferredSize(new Dimension(250, 96));
            drop.setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));
            drop.handler(files -> {
                for (File f : files) {
                    session.pushFile(f);
                    log("发送 " + f.getName());
                }
            });
            push.add(drop);
            push.add(gap(10));
            push.add(new UButton("选择文件发送", UButton.Kind.SOFT).onClick(() -> {
                JFileChooser fc = new JFileChooser();
                if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
                    session.pushFile(fc.getSelectedFile());
                }
            }));
            push.add(gap(8));
            push.add(pullStatus);
            side.add(push);
            side.add(gap(12));

            UCard clip = new UCard();
            clip.setLayout(new javax.swing.BoxLayout(clip, javax.swing.BoxLayout.Y_AXIS));
            clip.add(lbl("剪贴板", 13f, T.TEXT, true));
            clip.add(gap(10));
            clip.add(clipField);
            clip.add(gap(8));
            JPanel cb = row();
            cb.add(new UButton("写入并粘贴", UButton.Kind.SOFT).onClick(() -> {
                String t = clipField.getText();
                session.clipSet(t);
                session.text(t);
                log("已写入并请求粘贴（" + t.length() + " 字）");
            }));
            cb.add(hgap(8));
            cb.add(new UButton("读取", UButton.Kind.GHOST).onClick(() -> {
                session.clipGet();
                log("已请求读取被控端剪贴板");
            }));
            clip.add(cb);
            side.add(clip);
            side.add(gap(12));

            UCard logCard = new UCard();
            logCard.setLayout(new BorderLayout(0, 8));
            logCard.add(lbl("运行日志", 12f, T.TEXT_SUB, true), BorderLayout.NORTH);
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(T.f(11f));
            logArea.setForeground(T.TEXT_SUB);
            logArea.setLineWrap(true);
            logCard.add(scroll(logArea), BorderLayout.CENTER);
            side.add(logCard);

            body.add(side, BorderLayout.EAST);
            add(body, BorderLayout.CENTER);
        }

        void refresh() {
            if (session.isConnected()) {
                session.listFiles(currentPath);
            }
        }

        void onClosed() {
            SwingUtilities.invokeLater(() -> pullStatus.setText("未连接"));
        }

        void onFileList(final String path, final List<String[]> rows) {
            SwingUtilities.invokeLater(() -> {
                currentPath = path == null ? "" : path;
                pathLabel.setText(currentPath.isEmpty() ? "/" : currentPath);
                list.removeAll();
                if (rows.isEmpty()) {
                    list.add(lbl("（目录为空或没有权限）", 11.5f, T.TEXT_MUTE, false));
                }
                for (final String[] data : rows) {
                    final String name = data[0];
                    final long size = Long.parseLong(data[1]);
                    final boolean dir = "1".equals(data[2]);
                    JPanel r = new FlowRow();
                    r.setLayout(new BorderLayout());
                    r.setBorder(new EmptyBorder(8, 6, 8, 6));
                    JPanel col = new VBox();
                    col.add(lbl((dir ? "📁 " : "📄 ") + name, 12.5f, T.TEXT, !dir));
                    col.add(lbl(dir ? "目录" : human(size), 11f, T.TEXT_SUB, false));
                    r.add(col, BorderLayout.CENTER);
                    JPanel right = row();
                    if (dir) {
                        right.add(new UButton("打开", UButton.Kind.TEXT)
                                .onClick(() -> session.listFiles(join(currentPath, name))));
                    } else {
                        right.add(new UButton("下载", UButton.Kind.TEXT).onClick(() -> {
                            session.pullFile(join(currentPath, name));
                            log("开始下载 " + name);
                        }));
                    }
                    r.add(bar(right), BorderLayout.EAST);
                    list.add(r);
                }
                list.revalidate();
                list.repaint();
            });
        }

        void onPullBegin(final String name, long size) {
            SwingUtilities.invokeLater(() -> pullStatus.setText("正在接收 " + name + " …"));
        }

        void onPullChunk(byte[] data) {
            // 分片由 Session 落盘，这里只更新进度文案
        }

        void onPullEnd() {
            SwingUtilities.invokeLater(() -> {
                pullStatus.setText("已保存到 ~/Downloads/VANTA");
                pullStatus.setForeground(T.OK);
            });
        }

        void onPullError(final String msg) {
            SwingUtilities.invokeLater(() -> {
                pullStatus.setText("下载失败：" + msg);
                pullStatus.setForeground(T.DANGER);
            });
        }

        void onClip(final String text) {
            SwingUtilities.invokeLater(() -> clipField.setText(text));
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> logArea.append("[" + now() + "] " + msg + "\n"));
        }
    }

    /** 虚线拖放区。 */
    static final class DropBox extends JComponent {
        interface Sink {
            void take(List<File> files);
        }

        private Sink sink;
        private boolean hover;

        DropBox() {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            try {
                new DropTarget(this, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
                    @Override
                    public void drop(DropTargetDropEvent e) {
                        try {
                            e.acceptDrop(DnDConstants.ACTION_COPY);
                            @SuppressWarnings("unchecked")
                            List<File> files = (List<File>) e.getTransferable()
                                    .getTransferData(DataFlavor.javaFileListFlavor);
                            if (sink != null) {
                                sink.take(files);
                            }
                            e.dropComplete(true);
                        } catch (Throwable t) {
                            e.dropComplete(false);
                        }
                    }
                }, true);
            } catch (Throwable ignored) {
                // 没有 DnD 支持就只保留点击
            }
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
            });
        }

        void handler(Sink s) {
            sink = s;
        }

        @Override
        public Dimension getMaximumSize() {
            Dimension p = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, p.height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            aa(g2);
            fill(g2, hover ? T.ACCENT_SOFT : Color.WHITE, 0, 0, getWidth(), getHeight(), 10);
            g2.setColor(hover ? T.ACCENT : new Color(0xCFD6DE));
            g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                    0, new float[]{6, 4}, 0));
            g2.draw(new RoundRectangle2D.Float(1, 1, getWidth() - 2, getHeight() - 2, 20, 20));
            Font f = T.f(12f);
            String s = "拖放文件到此处发送到被控端";
            FontMetrics fm = g2.getFontMetrics(f);
            drawText(g2, s, f, T.TEXT_SUB, (getWidth() - fm.stringWidth(s)) / 2,
                    getHeight() / 2 + fm.getAscent() / 2 - 2);
            g2.dispose();
        }
    }

    /* ============================ 远程控制画面 ============================ */

    static final class SessionPage extends JPanel {
        private final VantaPc.Session session;
        private final VideoPanel video = new VideoPanel();
        private final JLabel title = lbl("未连接", 14f, T.TEXT, true);
        private final JLabel stats = lbl("", 11.5f, T.TEXT_SUB, false);
        private final JTextArea logArea = new JTextArea(6, 18);
        private final USegmented codec = new USegmented(new String[]{"H.264", "H.265"}, 0);
        private final USwitch audio = new USwitch(false);
        private final JPanel drawer = new VBox();

        SessionPage(final VantaPc.Session session) {
            this.session = session;
            setLayout(new BorderLayout());
            setBackground(T.BG);

            /* 顶栏 */
            JPanel top = new JPanel(new BorderLayout());
            top.setOpaque(false);
            top.setBorder(new EmptyBorder(10, 16, 10, 16));
            JPanel left = row();
            left.add(new UButton("‹ 返回", UButton.Kind.TEXT).onClick(() -> back()));
            left.add(hgap(12));
            left.add(title);
            left.add(hgap(14));
            left.add(stats);
            top.add(left, BorderLayout.WEST);

            JPanel right = row();
            right.add(new UButton("文件", UButton.Kind.GHOST).onClick(() -> {
                UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
                if (shell != null) {
                    shell.openFiles();
                }
            }));
            right.add(hgap(8));
            right.add(new UButton("断开连接", UButton.Kind.DANGER)
                    .onClick(() -> session.disconnect("手动断开")));
            top.add(bar(right), BorderLayout.EAST);
            add(top, BorderLayout.NORTH);

            /* 画面 */
            JPanel center = new JPanel(new BorderLayout());
            center.setOpaque(false);
            center.setBorder(new EmptyBorder(0, 16, 16, 16));
            center.add(video, BorderLayout.CENTER);
            add(center, BorderLayout.CENTER);

            /* 右侧抽屉 */
            drawer.setPreferredSize(new Dimension(268, 0));
            drawer.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 1, 0, 0, T.DIVIDER),
                    new EmptyBorder(14, 16, 14, 16)));
            drawer.add(lbl("画质 / 码率", 12.5f, T.TEXT, true));
            drawer.add(gap(10));
            JPanel grid = new JPanel(new GridLayout(2, 3, 6, 6));
            grid.setOpaque(false);
            String[][] presets = {
                    {"极省流", "2000000", "3"},
                    {"省流", "3000000", "2"},
                    {"标准", "4000000", "1"},
                    {"流畅", "6000000", "1"},
                    {"高清", "8000000", "1"},
                    {"极高", "16000000", "1"}};
            for (final String[] p : presets) {
                grid.add(new UButton(p[0], UButton.Kind.GHOST).onClick(
                        () -> session.quality(Integer.parseInt(p[1]), Integer.parseInt(p[2]))));
            }
            grid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 76));
            grid.setPreferredSize(new Dimension(236, 76));
            drawer.add(grid);
            drawer.add(gap(14));

            drawer.add(lbl("编码", 12f, T.TEXT_SUB, false));
            drawer.add(gap(6));
            codec.onChange(() -> session.codec(codec.selected() == 1 ? 1 : 0));
            drawer.add(codec);
            drawer.add(gap(6));
            drawer.add(lbl("H.265 更省带宽，需被控端支持", 10.5f, T.TEXT_MUTE, false));
            drawer.add(gap(12));

            JPanel audioRow = row();
            audioRow.add(lbl("转发被控端声音", 12.5f, T.TEXT, false));
            audioRow.add(hgap(8));
            audio.onChange(() -> session.audio(audio.isOn()));
            audioRow.add(audio);
            drawer.add(audioRow);
            drawer.add(gap(14));

            drawer.add(lbl("运行日志", 12.5f, T.TEXT, true));
            drawer.add(gap(6));
            logArea.setEditable(false);
            logArea.setOpaque(false);
            logArea.setFont(T.f(10.5f));
            logArea.setForeground(T.TEXT_SUB);
            logArea.setLineWrap(true);
            JScrollPane ls = Page.scroll(logArea);
            ls.setMaximumSize(new Dimension(Integer.MAX_VALUE, 240));
            ls.setPreferredSize(new Dimension(236, 160));
            drawer.add(ls);
            drawer.add(Box.createVerticalGlue());

            /* 底部工具条 */
            JPanel tools = row();
            tools.setOpaque(false);
            tools.setBorder(new EmptyBorder(0, 16, 14, 16));
            tools.add(tool("返回", () -> session.key(4)));
            tools.add(tool("主页", () -> session.key(3)));
            tools.add(tool("多任务", () -> session.key(187)));
            tools.add(tool("剪贴板", () -> {
                UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
                if (shell != null) {
                    shell.openFiles();
                }
            }));
            tools.add(tool("文件", () -> {
                UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
                if (shell != null) {
                    shell.openFiles();
                }
            }));
            JPanel south = new JPanel(new BorderLayout());
            south.setOpaque(false);
            south.add(tools, BorderLayout.WEST);
            add(south, BorderLayout.SOUTH);
            add(drawer, BorderLayout.EAST);

            video.setFocusable(true);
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
                    if (e.getButton() != MouseEvent.BUTTON1) {
                        return;
                    }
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
            video.addKeyListener(new java.awt.event.KeyAdapter() {
                @Override
                public void keyTyped(java.awt.event.KeyEvent e) {
                    char c = e.getKeyChar();
                    if (c >= 32 && c < 127) {
                        session.text(String.valueOf(c));
                    }
                }

                @Override
                public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) {
                        session.key(4);
                    }
                }
            });
        }

        private JComponent tool(String label, Runnable r) {
            UButton b = new UButton(label, UButton.Kind.GHOST);
            b.onClick(r);
            return b;
        }

        private void back() {
            session.disconnect("返回");
            UuShell shell = (UuShell) SwingUtilities.getAncestorOfClass(UuShell.class, this);
            if (shell != null) {
                shell.show(1);
            }
        }

        void onConnected(String dev, int w, int h) {
            title.setText(dev);
            stats.setText("● 已连接 " + w + "x" + h);
            stats.setForeground(T.OK);
            video.setHint("正在被控制");
        }

        void onClosed(String reason) {
            stats.setText("○ 已断开" + (reason == null ? "" : "：" + reason));
            stats.setForeground(T.WARN);
            video.setImage(null);
            video.setHint("已断开，回到「开始协助」重新连接");
        }

        void onJpeg(BufferedImage img) {
            SwingUtilities.invokeLater(() -> video.setImage(img));
        }

        void onStats(int fps, int kbps) {
            SwingUtilities.invokeLater(() -> stats.setText("● " + fps + " fps · " + kbps + " kbps"));
        }

        void log(String msg) {
            SwingUtilities.invokeLater(() -> {
                logArea.append("[" + now() + "] " + msg + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }
    }

    /* ============================ 自检 ============================ */

    static void selfCheck(UuShell shell, int page) {
        shell.show(page);
        Timer t = new Timer(1600, (ActionEvent e) -> {
            List<String> bad = new ArrayList<>();
            collectStretched(shell, bad);
            System.out.println("UI-CHECK page=" + page + " stretched=" + bad.size());
            for (String s : bad) {
                System.out.println("  " + s);
            }
            System.out.println("UI-CHECK done");
            System.exit(0);
        });
        t.setRepeats(false);
        t.start();
    }

    private static void collectStretched(Container c, List<String> out) {
        for (Component k : c.getComponents()) {
            boolean ours = k instanceof UButton || k instanceof USegmented || k instanceof UField
                    || k instanceof UCheck || k instanceof FlowRow || k instanceof USwitch;
            Dimension p = k.getPreferredSize();
            if (ours && p.height > 0 && k.getHeight() > p.height + 8) {
                out.add(k.getClass().getSimpleName() + " " + k.getWidth() + "x" + k.getHeight()
                        + " want " + p.width + "x" + p.height);
            }
            if (k instanceof Container) {
                collectStretched((Container) k, out);
            }
        }
    }

    static String human(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return (bytes / 1024) + " KB";
        }
        return String.format("%.1f MB", bytes / 1048576.0);
    }

    static String parentOf(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return "";
        }
        int i = path.lastIndexOf('/');
        return i <= 0 ? "" : path.substring(0, i);
    }

    static String join(String dir, String name) {
        return dir.isEmpty() ? "/" + name : dir + "/" + name;
    }
}
