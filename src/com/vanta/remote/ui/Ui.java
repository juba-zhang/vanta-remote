package com.vanta.remote.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * VANTA 设计系统（纯 framework，不依赖 AndroidX / Material）。
 *
 * 这一版对齐 grok-workspace 网页稿：暗色暖调 + 金色强调 + 苹方字体 + 照片背景卡片。
 *
 *   bg        #0E1116   近黑，略偏暖
 *   surface   #171C24   卡片
 *   surface-2 #222833   行 / 次级面
 *   fg        #F3EFE6   暖白正文
 *   muted     #9A9386   弱化文字
 *   primary   #C8A56A   金（主按钮、关键数字）
 *   border    #2C3340   1dp 描边
 *   danger    #D46A6A   断开 / 错误
 *
 * 圆角：卡片 24dp、行 16dp、按钮与分段选胶囊（高度一半）。
 */
public final class Ui {

    /* ---------------- 色板 ---------------- */
    public static final int BG = 0xFF0E1116;
    public static final int SURFACE = 0xFF171C24;
    public static final int SURFACE_2 = 0xFF222833;
    public static final int STROKE = 0xFF2C3340;
    public static final int TEXT = 0xFFF3EFE6;
    public static final int TEXT_DIM = 0xFF9A9386;
    public static final int TEXT_FAINT = 0xFF6A635A;

    /** 主强调色：金 */
    public static final int ACCENT = 0xFFC8A56A;
    /** 浅一档的金（中继标记等） */
    public static final int ACCENT_2 = 0xFFE0C48C;
    /** 金色底上的文字色 */
    public static final int ACCENT_FG = 0xFF1A140C;
    public static final int DANGER = 0xFFD46A6A;

    public static final int OK = 0xFF8FC79F;
    public static final int WARN = 0xFFD9A05F;
    public static final int ERR = 0xFFD46A6A;

    /* ---------------- 圆角 ---------------- */
    public static final float CARD_RADIUS = 24f;
    public static final float ROW_RADIUS = 16f;

    /* ---------------- 字体（苹方，来自 assets/fonts） ---------------- */
    public static Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    public static Typeface SANS_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    private static boolean fontsLoaded;

    /** 把 assets 里的苹方装进 SANS / SANS_MED；每个 Activity 的 onCreate 里先调一次。 */
    public static void initTypefaces(Context c) {
        if (fontsLoaded || c == null) return;
        fontsLoaded = true;
        try {
            SANS = Typeface.createFromAsset(c.getAssets(), "fonts/PingFangSC-Regular.ttf");
        } catch (Throwable ignored) {
            SANS = Typeface.create("sans-serif", Typeface.NORMAL);
        }
        try {
            SANS_MED = Typeface.createFromAsset(c.getAssets(), "fonts/PingFangSC-Medium.ttf");
        } catch (Throwable ignored) {
            SANS_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        }
    }

    /* ---------------- 单位 ---------------- */
    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int sp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().scaledDensity + 0.5f);
    }

    /* ---------------- Drawable 工厂 ---------------- */
    public static GradientDrawable solid(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable stroked(int fill, int strokeColor, float strokeDp,
                                           float radiusDp, Context c) {
        GradientDrawable d = solid(fill, radiusDp, c);
        d.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return d;
    }

    /** 金色渐层（品牌角标等）。 */
    public static GradientDrawable accentGradient(float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ACCENT, ACCENT_2});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static Drawable cardBackground(Context c) {
        return stroked(SURFACE, STROKE, 1, CARD_RADIUS, c);
    }

    /** 主按钮：金色胶囊 + 深色字。 */
    public static Drawable primaryButtonBackground(Context c) {
        return ripple(0x33FFF6E0, solid(ACCENT, 999, c));
    }

    /** 次按钮：surface-2 胶囊。 */
    public static Drawable secondaryButtonBackground(Context c) {
        return ripple(0x18FFFFFF, solid(SURFACE_2, 999, c));
    }

    /** 危险按钮（断开）：暗红胶囊。 */
    public static Drawable dangerButtonBackground(Context c) {
        return ripple(0x33FFFFFF, stroked(0xFF3A2024, 0xFF6E3A3A, 1, 999, c));
    }

    public static Drawable inputBackground(Context c) {
        return stroked(SURFACE, STROKE, 1, ROW_RADIUS, c);
    }

    /** 普通行背景（surface-2 + 16dp 圆角 + 点击反馈）。 */
    public static Drawable rowBackground(Context c) {
        return ripple(0x14FFFFFF, solid(SURFACE_2, ROW_RADIUS, c));
    }

    public static Drawable chipBackground(Context c, int tint) {
        return solid((tint & 0x00FFFFFF) | 0x26000000, 999, c);
    }

    public static Drawable ripple(int rippleColor, Drawable content) {
        return new RippleDrawable(android.content.res.ColorStateList.valueOf(rippleColor), content, null);
    }

    public static Drawable segmentSelected(Context c) {
        return solid(ACCENT, 999, c);
    }

    public static Drawable segmentTrack(Context c) {
        return solid(SURFACE, 999, c);
    }

    /** 品牌渐变（保留给需要整块暖色渐层的界面）。 */
    public static Drawable heroBackground(Context c) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF161A21, 0xFF0E1116});
        d.setCornerRadius(dp(c, CARD_RADIUS));
        return d;
    }

    public static StateListDrawable stateful(Drawable normal, Drawable pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{}, normal);
        return s;
    }

    /* ---------------- 文本 ---------------- */
    public static TextView text(Context c, String s, float sizeSp, int color) {
        initTypefaces(c);
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(SANS);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(sp(c, 3), 1f);
        return t;
    }

    /** 大标题（首页「远程控制」）。 */
    public static TextView hero(Context c, String s) {
        initTypefaces(c);
        TextView t = text(c, s, 27f, TEXT);
        t.setTypeface(SANS_MED);
        return t;
    }

    public static TextView cardTitle(Context c, String s) {
        initTypefaces(c);
        TextView t = text(c, s, 15f, TEXT);
        t.setTypeface(SANS_MED);
        return t;
    }

    public static TextView caption(Context c, String s) {
        return text(c, s, 13f, TEXT_DIM);
    }

    public static TextView faint(Context c, String s) {
        return text(c, s, 11.5f, TEXT_FAINT);
    }

    /** 金色字距拉开的小标签（VANTA 字样 / 卡片 kicker）。 */
    public static TextView kicker(Context c, String s) {
        initTypefaces(c);
        TextView t = text(c, s, 12f, ACCENT);
        t.setTypeface(SANS_MED);
        t.setLetterSpacing(0.26f);
        return t;
    }

    public static TextView mono(Context c, String s, float sizeSp, int color) {
        TextView t = text(c, s, sizeSp, color);
        t.setTypeface(MONO);
        return t;
    }

    /** 等宽 + 字间距（大号 PIN）。 */
    public static TextView monoWide(Context c, String s, float sizeSp, int color, float letterSpacing) {
        TextView t = mono(c, s, sizeSp, color);
        t.setLetterSpacing(letterSpacing);
        return t;
    }

    public static TextView chip(Context c, String s, int tint) {
        initTypefaces(c);
        TextView t = text(c, s, 11.5f, tint);
        t.setTypeface(SANS_MED);
        t.setBackground(chipBackground(c, tint));
        t.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
        return t;
    }

    public static View dot(Context c, int color, int sizeDp) {
        View v = new View(c);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        v.setBackground(d);
        int s = dp(c, sizeDp);
        v.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        return v;
    }

    /* ---------------- 容器 ---------------- */
    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** 卡片：surface + 1dp 描边 + 24dp 圆角 + 18dp 内边距 + 下方 12dp 间距。 */
    public static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(cardBackground(c));
        int p = dp(c, 18);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 12);
        l.setLayoutParams(lp);
        return l;
    }

    /**
     * 照片背景的 hero 卡片：整图 + 45% 黑罩 + 底部文案。
     * 返回 FrameLayout，调用方自己 setOnClickListener。
     */
    public static FrameLayout heroCard(Context c, int imageRes, String kickerText,
                                       String title, String sub) {
        initTypefaces(c);
        FrameLayout box = new FrameLayout(c);
        GradientDrawable bg = solid(0xFF0B0E12, CARD_RADIUS, c);
        box.setBackground(bg);
        box.setClipToOutline(true);

        ImageView img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setImageResource(imageRes);
        box.addView(img, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        View scrim = new View(c);
        scrim.setBackgroundColor(0x8C000000);
        box.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout col = column(c);
        int p = dp(c, 20);
        col.setPadding(p, dp(c, 78), p, p);
        col.addView(kicker(c, kickerText));
        TextView t = text(c, title, 21f, TEXT);
        t.setTypeface(SANS_MED);
        t.setPadding(0, dp(c, 7), 0, dp(c, 7));
        col.addView(t);
        if (sub != null && sub.length() > 0) {
            TextView s = text(c, sub, 12.5f, 0xD9F3EFE6);
            col.addView(s);
        }
        box.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        box.setMinimumHeight(dp(c, 196));
        return box;
    }

    /** 2 列统计格（地址 / 端口 / 码率 / root）。 */
    public static LinearLayout statGrid(Context c, String[][] pairs) {
        LinearLayout grid = column(c);
        int r = 0;
        while (r * 2 < pairs.length) {
            LinearLayout row = row(c);
            int start = r * 2;
            int end = Math.min(pairs.length, start + 2);
            for (int i = start; i < end; i++) {
                LinearLayout cell = column(c);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                cell.setLayoutParams(clp);
                TextView k = text(c, pairs[i][0], 12f, TEXT_DIM);
                cell.addView(k);
                TextView v = text(c, pairs[i][1], 14.5f, TEXT);
                v.setTypeface(SANS_MED);
                v.setPadding(0, dp(c, 3), 0, 0);
                v.setSingleLine(true);
                v.setEllipsize(TextUtils.TruncateAt.END);
                cell.addView(v);
                row.addView(cell);
            }
            if (r > 0) row.setPadding(0, dp(c, 14), 0, 0);
            grid.addView(row);
            r++;
        }
        return grid;
    }

    /* ---------------- 按钮 ---------------- */
    public static TextView primaryButton(Context c, String s, View.OnClickListener l) {
        initTypefaces(c);
        TextView t = text(c, s, 15f, ACCENT_FG);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(primaryButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, 50));
        t.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        return t;
    }

    public static TextView secondaryButton(Context c, String s, View.OnClickListener l) {
        initTypefaces(c);
        TextView t = text(c, s, 14.5f, TEXT);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(secondaryButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 18), dp(c, 13), dp(c, 18), dp(c, 13));
        return t;
    }

    /** 危险动作（断开连接）。 */
    public static TextView dangerButton(Context c, String s, View.OnClickListener l) {
        initTypefaces(c);
        TextView t = text(c, s, 15f, 0xFFF0C9C9);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(dangerButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, 50));
        t.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        return t;
    }

    /** 会话底栏的图标按钮：字形在上、标签在下。 */
    public static LinearLayout iconButton(Context c, String glyph, String label,
                                          View.OnClickListener l) {
        initTypefaces(c);
        LinearLayout b = column(c);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rowBackground(c));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(l);
        b.setPadding(dp(c, 2), dp(c, 9), dp(c, 2), dp(c, 9));
        TextView g = text(c, glyph, 17f, TEXT);
        g.setGravity(Gravity.CENTER);
        b.addView(g);
        if (label != null && label.length() > 0) {
            TextView lb = text(c, label, 10.5f, TEXT_DIM);
            lb.setGravity(Gravity.CENTER);
            lb.setPadding(0, dp(c, 5), 0, 0);
            b.addView(lb);
        }
        return b;
    }

    /* ---------------- 输入 ---------------- */
    public static EditText input(Context c, String hint) {
        initTypefaces(c);
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(TEXT_FAINT);
        e.setTextColor(TEXT);
        e.setTextSize(15f);
        e.setTypeface(SANS);
        e.setSingleLine(true);
        e.setBackground(inputBackground(c));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setMinHeight(dp(c, 50));
        return e;
    }

    /* ---------------- 其它 ---------------- */
    public static LinearLayout.LayoutParams lpMatchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    public static LinearLayout.LayoutParams lpWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    public static View space(Context c, float dpHeight) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dpHeight)));
        return v;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
        lp.topMargin = dp(c, 12);
        lp.bottomMargin = dp(c, 10);
        v.setLayoutParams(lp);
        return v;
    }

    /* ---------------- 分段选择器 ---------------- */
    public interface OnSegmentChanged {
        void onChanged(int index);
    }

    public static LinearLayout segmented(Context c, String[] labels, int selected,
                                         OnSegmentChanged cb) {
        initTypefaces(c);
        LinearLayout track = row(c);
        track.setBackground(segmentTrack(c));
        track.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        for (int i = 0; i < labels.length; i++) {
            TextView t = text(c, labels[i], 13.5f, TEXT_DIM);
            t.setTypeface(SANS_MED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(c, 10), 0, dp(c, 10));
            t.setTag(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            track.addView(t, lp);
        }
        setSegmentSelected(track, selected);
        if (cb != null) {
            for (int i = 0; i < track.getChildCount(); i++) {
                final int idx = i;
                track.getChildAt(i).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        ViewGroup parent = (ViewGroup) v.getParent();
                        setSegmentSelected(parent, idx);
                        cb.onChanged(idx);
                    }
                });
            }
        }
        return track;
    }

    public static void setSegmentSelected(ViewGroup track, int selected) {
        Context c = track.getContext();
        for (int i = 0; i < track.getChildCount(); i++) {
            View v = track.getChildAt(i);
            if (!(v instanceof TextView)) continue;
            TextView t = (TextView) v;
            if (i == selected) {
                t.setTextColor(ACCENT_FG);
                t.setBackground(segmentSelected(c));
            } else {
                t.setTextColor(TEXT_DIM);
                t.setBackground(null);
            }
        }
    }

    /* ---------------- 底部弹层 ---------------- */
    public static Dialog sheet(Context c, String title, View content) {
        return sheet(c, title, content, null);
    }

    /**
     * 底部弹层：标题栏固定（含 ✕）、正文可滚动（最高 62% 屏幕）、footer 固定不滚动。
     */
    public static Dialog sheet(Context c, String title, View content, View footer) {
        initTypefaces(c);
        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = column(c);
        root.setBackground(sheetBackground(c));
        int p = dp(c, 20);
        root.setPadding(p, dp(c, 8), p, dp(c, 20));

        View handle = new View(c);
        GradientDrawable hd = new GradientDrawable();
        hd.setShape(GradientDrawable.RECTANGLE);
        hd.setCornerRadius(dp(c, 999));
        hd.setColor(0xFF3B444F);
        handle.setBackground(hd);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(c, 40), dp(c, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(c, 14);
        handle.setLayoutParams(hlp);
        root.addView(handle);

        if (!TextUtils.isEmpty(title)) {
            LinearLayout titleRow = row(c);
            TextView t = cardTitle(c, title);
            t.setTextSize(16.5f);
            t.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            titleRow.addView(t);
            TextView close = text(c, "✕", 15f, TEXT_DIM);
            close.setGravity(Gravity.CENTER);
            close.setPadding(dp(c, 12), dp(c, 2), dp(c, 2), dp(c, 6));
            close.setClickable(true);
            close.setBackground(ripple(0x22FFFFFF, solid(0x00000000, 999, c)));
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    d.dismiss();
                }
            });
            titleRow.addView(close);
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            trlp.bottomMargin = dp(c, 14);
            titleRow.setLayoutParams(trlp);
            root.addView(titleRow);
        }

        if (content != null) {
            final ScrollView sv = new ScrollView(c);
            sv.addView(content, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT));
            sv.setVerticalScrollBarEnabled(true);
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            root.addView(sv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            final int cap = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.62f);
            d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
                @Override
                public void onShow(android.content.DialogInterface dialog) {
                    int h = sv.getHeight();
                    if (h > cap) {
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) sv.getLayoutParams();
                        lp.height = cap;
                        sv.setLayoutParams(lp);
                    }
                }
            });
        }

        if (footer != null) {
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(c, 12);
            root.addView(footer, flp);
        }

        d.setContentView(root);
        d.setCanceledOnTouchOutside(true);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attrs = w.getAttributes();
            attrs.dimAmount = 0.6f;
            w.setAttributes(attrs);
        }
        return d;
    }

    private static Drawable sheetBackground(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(SURFACE);
        float r = dp(c, CARD_RADIUS);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        d.setStroke(Math.max(1, dp(c, 1)), STROKE);
        return d;
    }

    /** 弹层里的一行可选项：surface-2 圆角行，选中时左侧有金色勾。 */
    public static LinearLayout sheetItem(Context c, String label, String sub, boolean checked,
                                         View.OnClickListener l) {
        initTypefaces(c);
        LinearLayout row = row(c);
        row.setBackground(ripple(0x18FFFFFF, solid(checked ? 0xFF2A2F3A : SURFACE_2, ROW_RADIUS, c)));
        row.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        row.setLayoutParams(lp);

        LinearLayout col = column(c);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = text(c, label, 14.5f, checked ? ACCENT : TEXT);
        t.setTypeface(SANS_MED);
        col.addView(t);
        if (!TextUtils.isEmpty(sub)) {
            TextView s = text(c, sub, 12f, TEXT_DIM);
            s.setPadding(0, dp(c, 3), 0, 0);
            col.addView(s);
        }
        row.addView(col);

        if (checked) {
            TextView tick = text(c, "✓", 15f, ACCENT);
            tick.setTypeface(SANS_MED);
            tick.setPadding(dp(c, 10), 0, 0, 0);
            row.addView(tick);
        }
        return row;
    }
}
