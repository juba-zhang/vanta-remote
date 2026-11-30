package com.vanta.remote.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * VANTA 安卓端设计系统。
 *
 * 按《VANTA 安卓端 UI 设计稿》：
 *   背景 #0A0B0D · 面板 #121418 · 边线 #2A2E37
 *   文字 #EAECF0 · 强调 #6EA8FF · 在线 #5FD4A0
 *   系统无衬线（Roboto / Noto Sans SC），数字与地址用等宽
 *   触控目标不小于 44dp
 */
public final class Ui {

    public static final int BG = 0xFF0A0B0D;
    public static final int SURFACE = 0xFF121418;
    public static final int SURFACE_2 = 0xFF171B21;
    public static final int STROKE = 0xFF2A2E37;
    public static final int TEXT = 0xFFEAECF0;
    public static final int TEXT_DIM = 0xFF9BA1AC;
    public static final int TEXT_FAINT = 0xFF6B7280;

    public static final int ACCENT = 0xFF6EA8FF;
    public static final int ACCENT_2 = 0xFFA6C8FF;
    public static final int ACCENT_FG = 0xFF0A0B0D;
    public static final int OK = 0xFF5FD4A0;
    public static final int WARN = 0xFFE8B45F;
    public static final int ERR = 0xFFF0736E;
    public static final int DANGER = ERR;

    public static final float CARD_RADIUS = 16f;
    public static final float ROW_RADIUS = 12f;
    public static final int MIN_TOUCH_DP = 48;

    public static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface SANS_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    public static void initTypefaces(Context c) {
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int sp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().scaledDensity + 0.5f);
    }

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

    public static Drawable primaryButtonBackground(Context c) {
        return ripple(0x336EA8FF, solid(ACCENT, ROW_RADIUS, c));
    }

    public static Drawable secondaryButtonBackground(Context c) {
        return ripple(0x18FFFFFF, stroked(SURFACE_2, STROKE, 1, ROW_RADIUS, c));
    }

    public static Drawable dangerButtonBackground(Context c) {
        return ripple(0x33F0736E, stroked(0x00000000, ERR, 1.5f, ROW_RADIUS, c));
    }

    public static Drawable inputBackground(Context c) {
        return stroked(SURFACE, STROKE, 1, ROW_RADIUS, c);
    }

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

    public static Drawable heroBackground(Context c) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF121418, 0xFF0A0B0D});
        d.setCornerRadius(dp(c, CARD_RADIUS));
        return d;
    }

    public static StateListDrawable stateful(Drawable normal, Drawable pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{}, normal);
        return s;
    }

    public static TextView text(Context c, String s, float sizeSp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(SANS);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(sp(c, 3), 1f);
        return t;
    }

    public static TextView hero(Context c, String s) {
        TextView t = text(c, s, 26f, TEXT);
        t.setTypeface(SANS_MED);
        return t;
    }

    public static TextView cardTitle(Context c, String s) {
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

    public static TextView kicker(Context c, String s) {
        TextView t = text(c, s, 12f, ACCENT);
        t.setTypeface(SANS_MED);
        t.setLetterSpacing(0.18f);
        return t;
    }

    public static TextView mono(Context c, String s, float sizeSp, int color) {
        TextView t = text(c, s, sizeSp, color);
        t.setTypeface(MONO);
        return t;
    }

    public static TextView monoWide(Context c, String s, float sizeSp, int color, float letterSpacing) {
        TextView t = mono(c, s, sizeSp, color);
        t.setLetterSpacing(letterSpacing);
        return t;
    }

    public static TextView chip(Context c, String s, int tint) {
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

    public static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(cardBackground(c));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 12);
        l.setLayoutParams(lp);
        return l;
    }

    public static LinearLayout bigCard(Context c, String title, String sub, String badge,
                                       int badgeColor, View.OnClickListener l) {
        LinearLayout card = column(c);
        card.setBackground(ripple(0x14FFFFFF, stroked(SURFACE, STROKE, 1, CARD_RADIUS, c)));
        int p = dp(c, 18);
        card.setPadding(p, p, p, p);
        card.setMinimumHeight(dp(c, 96));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 10);
        card.setLayoutParams(lp);

        LinearLayout head = row(c);
        TextView t = text(c, title, 17f, TEXT);
        t.setTypeface(SANS_MED);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(t);
        if (badge != null && badge.length() > 0) {
            head.addView(chip(c, badge, badgeColor));
        }
        TextView arrow = text(c, "\u203a", 20f, TEXT_FAINT);
        arrow.setPadding(dp(c, 8), 0, 0, 0);
        head.addView(arrow);
        card.addView(head);

        TextView s = text(c, sub, 12.5f, TEXT_DIM);
        s.setPadding(0, dp(c, 6), 0, 0);
        card.addView(s);
        return card;
    }

    public static LinearLayout kvRow(Context c, String label, String value) {
        LinearLayout r = row(c);
        r.setPadding(0, dp(c, 7), 0, dp(c, 7));
        TextView l = text(c, label, 12.5f, TEXT_DIM);
        l.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(l);
        TextView v = text(c, value, 13f, TEXT);
        v.setTypeface(SANS_MED);
        v.setGravity(Gravity.END);
        r.addView(v);
        return r;
    }

    public static LinearLayout switchRow(Context c, String label, String sub, boolean on,
                                         final OnSwitchChange cb) {
        final LinearLayout r = row(c);
        r.setPadding(0, dp(c, 8), 0, dp(c, 8));
        r.setClickable(true);
        r.setFocusable(true);
        LinearLayout col = column(c);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView l = text(c, label, 13.5f, TEXT);
        l.setTypeface(SANS_MED);
        col.addView(l);
        if (sub != null && sub.length() > 0) {
            TextView s = text(c, sub, 11.5f, TEXT_FAINT);
            s.setPadding(0, dp(c, 3), 0, 0);
            col.addView(s);
        }
        r.addView(col);

        final SwitchView sw = new SwitchView(c, on);
        r.addView(sw);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !sw.isOn();
                sw.setOn(next);
                if (cb != null) cb.onChanged(next);
            }
        });
        return r;
    }

    public interface OnSwitchChange {
        void onChanged(boolean on);
    }

    public static final class SwitchView extends View {
        private boolean on;
        private final int w;
        private final int h;

        public SwitchView(Context c, boolean on) {
            super(c);
            this.on = on;
            w = dp(c, 44);
            h = dp(c, 24);
            setLayoutParams(new LinearLayout.LayoutParams(w, h));
        }

        public boolean isOn() {
            return on;
        }

        public void setOn(boolean v) {
            on = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(on ? ACCENT : SURFACE_2);
            float r = h / 2f;
            canvas.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(STROKE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(on ? ACCENT_FG : TEXT_DIM);
            float knob = h - dp(getContext(), 6);
            float cx = on ? (w - h / 2f) : (h / 2f);
            canvas.drawCircle(cx, h / 2f, knob / 2f, p);
        }
    }

    public static TextView primaryButton(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 15f, ACCENT_FG);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(primaryButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, MIN_TOUCH_DP));
        t.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        return t;
    }

    public static TextView secondaryButton(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 14.5f, TEXT);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(secondaryButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, MIN_TOUCH_DP));
        t.setPadding(dp(c, 18), dp(c, 13), dp(c, 18), dp(c, 13));
        return t;
    }

    public static TextView dangerButton(Context c, String s, View.OnClickListener l) {
        TextView t = text(c, s, 15f, ERR);
        t.setTypeface(SANS_MED);
        t.setGravity(Gravity.CENTER);
        t.setBackground(dangerButtonBackground(c));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        t.setMinHeight(dp(c, MIN_TOUCH_DP));
        t.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        return t;
    }

    public static LinearLayout iconButton(Context c, String glyph, String label,
                                          View.OnClickListener l) {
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

    public static EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(TEXT_FAINT);
        e.setTextColor(TEXT);
        e.setTextSize(15f);
        e.setTypeface(SANS);
        e.setSingleLine(true);
        e.setBackground(inputBackground(c));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setMinHeight(dp(c, MIN_TOUCH_DP));
        return e;
    }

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
        lp.topMargin = dp(c, 10);
        lp.bottomMargin = dp(c, 8);
        v.setLayoutParams(lp);
        return v;
    }

    public interface OnSegmentChanged {
        void onChanged(int index);
    }

    public static LinearLayout segmented(Context c, String[] labels, int selected,
                                         OnSegmentChanged cb) {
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

    public static Dialog sheet(Context c, String title, View content) {
        return sheet(c, title, content, null);
    }

    public static Dialog sheet(Context c, String title, View content, View footer) {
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
        hd.setColor(0xFF3B414C);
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
            TextView close = text(c, "\u2715", 15f, TEXT_DIM);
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

    public static LinearLayout sheetItem(Context c, String label, String sub, boolean checked,
                                         View.OnClickListener l) {
        LinearLayout row = row(c);
        row.setBackground(ripple(0x18FFFFFF, solid(checked ? 0xFF232A33 : SURFACE_2, ROW_RADIUS, c)));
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
            TextView tick = text(c, "\u2713", 15f, ACCENT);
            tick.setTypeface(SANS_MED);
            tick.setPadding(dp(c, 10), 0, 0, 0);
            row.addView(tick);
        }
        return row;
    }
}