package com.vanta.remote.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * VANTA 安卓端设计系统。
 *
 * 按《VANTA 安卓端 UI 设计稿》：
 *   背景 #0A0B0D · 面板 #121418 · 边线 #2A2E37
 *   文字 #EAECF0 · 强调 #6EA8FF · 在线 #5FD4A0
 *   系统无衬线（Roboto / Noto Sans SC），数字与地址用等宽
 *   触控目标不小于 44dp
 */
object Ui {

    const val BG: Int = 0xFF0A0B0D.toInt()
    const val SURFACE: Int = 0xFF121418.toInt()
    const val SURFACE_2: Int = 0xFF171B21.toInt()
    const val STROKE: Int = 0xFF2A2E37.toInt()
    const val TEXT: Int = 0xFFEAECF0.toInt()
    const val TEXT_DIM: Int = 0xFF9BA1AC.toInt()
    const val TEXT_FAINT: Int = 0xFF6B7280.toInt()

    const val ACCENT: Int = 0xFF6EA8FF.toInt()
    const val ACCENT_2: Int = 0xFFA6C8FF.toInt()
    const val ACCENT_FG: Int = 0xFF0A0B0D.toInt()
    const val OK: Int = 0xFF5FD4A0.toInt()
    const val WARN: Int = 0xFFE8B45F.toInt()
    const val ERR: Int = 0xFFF0736E.toInt()
    const val DANGER: Int = ERR

    const val CARD_RADIUS: Float = 16f
    const val ROW_RADIUS: Float = 12f
    const val MIN_TOUCH_DP: Int = 48

    @JvmField
    val SANS: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    @JvmField
    val SANS_MED: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    @JvmField
    val MONO: Typeface = Typeface.create("monospace", Typeface.NORMAL)

    @JvmStatic
    fun initTypefaces(c: Context) {
    }

    @JvmStatic
    fun dp(c: Context, v: Float): Int {
        return (v * c.resources.displayMetrics.density + 0.5f).toInt()
    }

    @JvmStatic
    fun sp(c: Context, v: Float): Int {
        return (v * c.resources.displayMetrics.scaledDensity + 0.5f).toInt()
    }

    @JvmStatic
    fun solid(color: Int, radiusDp: Float, c: Context): GradientDrawable {
        val d = GradientDrawable()
        d.setShape(GradientDrawable.RECTANGLE)
        d.setColor(color)
        d.setCornerRadius(dp(c, radiusDp).toFloat())
        return d
    }

    @JvmStatic
    fun stroked(fill: Int, strokeColor: Int, strokeDp: Float,
                radiusDp: Float, c: Context): GradientDrawable {
        val d = solid(fill, radiusDp, c)
        d.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor)
        return d
    }

    @JvmStatic
    fun accentGradient(radiusDp: Float, c: Context): GradientDrawable {
        val d = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(ACCENT, ACCENT_2))
        d.setCornerRadius(dp(c, radiusDp).toFloat())
        return d
    }

    @JvmStatic
    fun cardBackground(c: Context): Drawable {
        return stroked(SURFACE, STROKE, 1f, CARD_RADIUS, c)
    }

    @JvmStatic
    fun primaryButtonBackground(c: Context): Drawable {
        return ripple(0x336EA8FF, solid(ACCENT, ROW_RADIUS, c))
    }

    @JvmStatic
    fun secondaryButtonBackground(c: Context): Drawable {
        return ripple(0x18FFFFFF, stroked(SURFACE_2, STROKE, 1f, ROW_RADIUS, c))
    }

    @JvmStatic
    fun dangerButtonBackground(c: Context): Drawable {
        return ripple(0x33F0736E, stroked(0x00000000, ERR, 1.5f, ROW_RADIUS, c))
    }

    @JvmStatic
    fun inputBackground(c: Context): Drawable {
        return stroked(SURFACE, STROKE, 1f, ROW_RADIUS, c)
    }

    @JvmStatic
    fun rowBackground(c: Context): Drawable {
        return ripple(0x14FFFFFF, solid(SURFACE_2, ROW_RADIUS, c))
    }

    @JvmStatic
    fun chipBackground(c: Context, tint: Int): Drawable {
        return solid((tint and 0x00FFFFFF) or 0x26000000, 999f, c)
    }

    @JvmStatic
    fun ripple(rippleColor: Int, content: Drawable): Drawable {
        return RippleDrawable(android.content.res.ColorStateList.valueOf(rippleColor), content, null)
    }

    @JvmStatic
    fun segmentSelected(c: Context): Drawable {
        return solid(ACCENT, 999f, c)
    }

    @JvmStatic
    fun segmentTrack(c: Context): Drawable {
        return solid(SURFACE, 999f, c)
    }

    @JvmStatic
    fun heroBackground(c: Context): Drawable {
        val d = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF121418.toInt(), 0xFF0A0B0D.toInt()))
        d.setCornerRadius(dp(c, CARD_RADIUS).toFloat())
        return d
    }

    @JvmStatic
    fun stateful(normal: Drawable, pressed: Drawable): StateListDrawable {
        val s = StateListDrawable()
        s.addState(intArrayOf(android.R.attr.state_pressed), pressed)
        s.addState(intArrayOf(), normal)
        return s
    }

    @JvmStatic
    fun text(c: Context, s: String, sizeSp: Float, color: Int): TextView {
        val t = TextView(c)
        t.setText(s)
        t.setTextSize(sizeSp)
        t.setTextColor(color)
        t.setTypeface(SANS)
        t.setIncludeFontPadding(false)
        t.setLineSpacing(sp(c, 3f).toFloat(), 1f)
        return t
    }

    @JvmStatic
    fun hero(c: Context, s: String): TextView {
        val t = text(c, s, 26f, TEXT)
        t.setTypeface(SANS_MED)
        return t
    }

    @JvmStatic
    fun cardTitle(c: Context, s: String): TextView {
        val t = text(c, s, 15f, TEXT)
        t.setTypeface(SANS_MED)
        return t
    }

    @JvmStatic
    fun caption(c: Context, s: String): TextView {
        return text(c, s, 13f, TEXT_DIM)
    }

    @JvmStatic
    fun faint(c: Context, s: String): TextView {
        return text(c, s, 11.5f, TEXT_FAINT)
    }

    @JvmStatic
    fun kicker(c: Context, s: String): TextView {
        val t = text(c, s, 12f, ACCENT)
        t.setTypeface(SANS_MED)
        t.setLetterSpacing(0.18f)
        return t
    }

    @JvmStatic
    fun mono(c: Context, s: String, sizeSp: Float, color: Int): TextView {
        val t = text(c, s, sizeSp, color)
        t.setTypeface(MONO)
        return t
    }

    @JvmStatic
    fun monoWide(c: Context, s: String, sizeSp: Float, color: Int, letterSpacing: Float): TextView {
        val t = mono(c, s, sizeSp, color)
        t.setLetterSpacing(letterSpacing)
        return t
    }

    @JvmStatic
    fun chip(c: Context, s: String, tint: Int): TextView {
        val t = text(c, s, 11.5f, tint)
        t.setTypeface(SANS_MED)
        t.setBackground(chipBackground(c, tint))
        t.setPadding(dp(c, 9f), dp(c, 4f), dp(c, 9f), dp(c, 4f))
        return t
    }

    @JvmStatic
    fun dot(c: Context, color: Int, sizeDp: Int): View {
        val v = View(c)
        val d = GradientDrawable()
        d.setShape(GradientDrawable.OVAL)
        d.setColor(color)
        v.setBackground(d)
        val s = dp(c, sizeDp.toFloat())
        v.setLayoutParams(LinearLayout.LayoutParams(s, s))
        return v
    }

    @JvmStatic
    fun column(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.setOrientation(LinearLayout.VERTICAL)
        return l
    }

    @JvmStatic
    fun row(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.setOrientation(LinearLayout.HORIZONTAL)
        l.setGravity(Gravity.CENTER_VERTICAL)
        return l
    }

    @JvmStatic
    fun card(c: Context): LinearLayout {
        val l = column(c)
        l.setBackground(cardBackground(c))
        val p = dp(c, 16f)
        l.setPadding(p, p, p, p)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(c, 12f)
        l.setLayoutParams(lp)
        return l
    }

    @JvmStatic
    fun bigCard(c: Context, title: String, sub: String, badge: String?,
                badgeColor: Int, l: View.OnClickListener): LinearLayout {
        val cardView = column(c)
        cardView.setBackground(ripple(0x14FFFFFF, stroked(SURFACE, STROKE, 1f, CARD_RADIUS, c)))
        val p = dp(c, 18f)
        cardView.setPadding(p, p, p, p)
        cardView.setMinimumHeight(dp(c, 96f))
        cardView.setClickable(true)
        cardView.setFocusable(true)
        cardView.setOnClickListener(l)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(c, 10f)
        cardView.setLayoutParams(lp)

        val head = row(c)
        val t = text(c, title, 17f, TEXT)
        t.setTypeface(SANS_MED)
        t.setLayoutParams(LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(t)
        if (badge != null && badge.isNotEmpty()) {
            head.addView(chip(c, badge, badgeColor))
        }
        val arrow = text(c, "\u203a", 20f, TEXT_FAINT)
        arrow.setPadding(dp(c, 8f), 0, 0, 0)
        head.addView(arrow)
        cardView.addView(head)

        val s = text(c, sub, 12.5f, TEXT_DIM)
        s.setPadding(0, dp(c, 6f), 0, 0)
        cardView.addView(s)
        return cardView
    }

    @JvmStatic
    fun kvRow(c: Context, label: String, value: String): LinearLayout {
        val r = row(c)
        r.setPadding(0, dp(c, 7f), 0, dp(c, 7f))
        val l = text(c, label, 12.5f, TEXT_DIM)
        l.setLayoutParams(LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(l)
        val v = text(c, value, 13f, TEXT)
        v.setTypeface(SANS_MED)
        v.setGravity(Gravity.END)
        r.addView(v)
        return r
    }

    @JvmStatic
    fun switchRow(c: Context, label: String, sub: String?, on: Boolean,
                  cb: OnSwitchChange?): LinearLayout {
        val r = row(c)
        r.setPadding(0, dp(c, 8f), 0, dp(c, 8f))
        r.setClickable(true)
        r.setFocusable(true)
        val col = column(c)
        col.setLayoutParams(LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val l = text(c, label, 13.5f, TEXT)
        l.setTypeface(SANS_MED)
        col.addView(l)
        if (sub != null && sub.isNotEmpty()) {
            val s = text(c, sub, 11.5f, TEXT_FAINT)
            s.setPadding(0, dp(c, 3f), 0, 0)
            col.addView(s)
        }
        r.addView(col)

        val sw = SwitchView(c, on)
        r.addView(sw)
        r.setOnClickListener {
            val next = !sw.isOn()
            sw.setOn(next)
            if (cb != null) cb.onChanged(next)
        }
        return r
    }

    fun interface OnSwitchChange {
        fun onChanged(on: Boolean)
    }

    class SwitchView(c: Context, on: Boolean) : View(c) {
        private var on: Boolean
        private val w: Int
        private val h: Int

        init {
            this.on = on
            w = Ui.dp(c, 44f)
            h = Ui.dp(c, 24f)
            setLayoutParams(LinearLayout.LayoutParams(w, h))
        }

        fun isOn(): Boolean {
            return on
        }

        fun setOn(v: Boolean) {
            on = v
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.setColor(if (on) Ui.ACCENT else Ui.SURFACE_2)
            val r = h / 2f
            canvas.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, p)
            p.setColor(Ui.STROKE)
            p.setStyle(Paint.Style.STROKE)
            p.setStrokeWidth(1f)
            canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, p)
            p.setStyle(Paint.Style.FILL)
            p.setColor(if (on) Ui.ACCENT_FG else Ui.TEXT_DIM)
            val knob = (h - Ui.dp(context, 6f)).toFloat()
            val cx = if (on) (w - h / 2f) else (h / 2f)
            canvas.drawCircle(cx, h / 2f, knob / 2f, p)
        }
    }

    @JvmStatic
    fun primaryButton(c: Context, s: String, l: View.OnClickListener): TextView {
        val t = text(c, s, 15f, ACCENT_FG)
        t.setTypeface(SANS_MED)
        t.setGravity(Gravity.CENTER)
        t.setBackground(primaryButtonBackground(c))
        t.setClickable(true)
        t.setFocusable(true)
        t.setOnClickListener(l)
        t.setMinHeight(dp(c, MIN_TOUCH_DP.toFloat()))
        t.setPadding(dp(c, 18f), dp(c, 14f), dp(c, 18f), dp(c, 14f))
        return t
    }

    @JvmStatic
    fun secondaryButton(c: Context, s: String, l: View.OnClickListener): TextView {
        val t = text(c, s, 14.5f, TEXT)
        t.setTypeface(SANS_MED)
        t.setGravity(Gravity.CENTER)
        t.setBackground(secondaryButtonBackground(c))
        t.setClickable(true)
        t.setFocusable(true)
        t.setOnClickListener(l)
        t.setMinHeight(dp(c, MIN_TOUCH_DP.toFloat()))
        t.setPadding(dp(c, 18f), dp(c, 13f), dp(c, 18f), dp(c, 13f))
        return t
    }

    @JvmStatic
    fun dangerButton(c: Context, s: String, l: View.OnClickListener): TextView {
        val t = text(c, s, 15f, ERR)
        t.setTypeface(SANS_MED)
        t.setGravity(Gravity.CENTER)
        t.setBackground(dangerButtonBackground(c))
        t.setClickable(true)
        t.setFocusable(true)
        t.setOnClickListener(l)
        t.setMinHeight(dp(c, MIN_TOUCH_DP.toFloat()))
        t.setPadding(dp(c, 18f), dp(c, 14f), dp(c, 18f), dp(c, 14f))
        return t
    }

    @JvmStatic
    fun iconButton(c: Context, glyph: String, label: String?,
                   l: View.OnClickListener): LinearLayout {
        val b = column(c)
        b.setGravity(Gravity.CENTER)
        b.setBackground(rowBackground(c))
        b.setClickable(true)
        b.setFocusable(true)
        b.setOnClickListener(l)
        b.setPadding(dp(c, 2f), dp(c, 9f), dp(c, 2f), dp(c, 9f))
        val g = text(c, glyph, 17f, TEXT)
        g.setGravity(Gravity.CENTER)
        b.addView(g)
        if (label != null && label.isNotEmpty()) {
            val lb = text(c, label, 10.5f, TEXT_DIM)
            lb.setGravity(Gravity.CENTER)
            lb.setPadding(0, dp(c, 5f), 0, 0)
            b.addView(lb)
        }
        return b
    }

    @JvmStatic
    fun input(c: Context, hint: String): EditText {
        val e = EditText(c)
        e.setHint(hint)
        e.setHintTextColor(TEXT_FAINT)
        e.setTextColor(TEXT)
        e.setTextSize(15f)
        e.setTypeface(SANS)
        e.setSingleLine(true)
        e.setBackground(inputBackground(c))
        e.setPadding(dp(c, 14f), dp(c, 12f), dp(c, 14f), dp(c, 12f))
        e.setMinHeight(dp(c, MIN_TOUCH_DP.toFloat()))
        return e
    }

    @JvmStatic
    fun lpMatchWrap(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    @JvmStatic
    fun lpWrap(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    @JvmStatic
    fun space(c: Context, dpHeight: Float): View {
        val v = View(c)
        v.setLayoutParams(LinearLayout.LayoutParams(1, dp(c, dpHeight)))
        return v
    }

    @JvmStatic
    fun divider(c: Context): View {
        val v = View(c)
        v.setBackgroundColor(STROKE)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1f)))
        lp.topMargin = dp(c, 10f)
        lp.bottomMargin = dp(c, 8f)
        v.setLayoutParams(lp)
        return v
    }

    fun interface OnSegmentChanged {
        fun onChanged(index: Int)
    }

    @JvmStatic
    fun segmented(c: Context, labels: Array<String>, selected: Int,
                  cb: OnSegmentChanged?): LinearLayout {
        val track = row(c)
        track.setBackground(segmentTrack(c))
        track.setPadding(dp(c, 4f), dp(c, 4f), dp(c, 4f), dp(c, 4f))
        for (i in labels.indices) {
            val t = text(c, labels[i], 13.5f, TEXT_DIM)
            t.setTypeface(SANS_MED)
            t.setGravity(Gravity.CENTER)
            t.setPadding(0, dp(c, 10f), 0, dp(c, 10f))
            t.setTag(i)
            val lp = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            track.addView(t, lp)
        }
        setSegmentSelected(track, selected)
        if (cb != null) {
            for (i in 0 until track.childCount) {
                val idx = i
                track.getChildAt(i).setOnClickListener { v ->
                    val parent = v.parent as ViewGroup
                    setSegmentSelected(parent, idx)
                    cb.onChanged(idx)
                }
            }
        }
        return track
    }

    @JvmStatic
    fun setSegmentSelected(track: ViewGroup, selected: Int) {
        val c = track.context
        for (i in 0 until track.childCount) {
            val v = track.getChildAt(i)
            if (v !is TextView) continue
            if (i == selected) {
                v.setTextColor(ACCENT_FG)
                v.setBackground(segmentSelected(c))
            } else {
                v.setTextColor(TEXT_DIM)
                v.setBackground(null)
            }
        }
    }

    @JvmStatic
    fun sheet(c: Context, title: String?, content: View?): Dialog {
        return sheet(c, title, content, null)
    }

    @JvmStatic
    fun sheet(c: Context, title: String?, content: View?, footer: View?): Dialog {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = column(c)
        root.setBackground(sheetBackground(c))
        val p = dp(c, 20f)
        root.setPadding(p, dp(c, 8f), p, dp(c, 20f))

        val handle = View(c)
        val hd = GradientDrawable()
        hd.setShape(GradientDrawable.RECTANGLE)
        hd.setCornerRadius(dp(c, 999f).toFloat())
        hd.setColor(0xFF3B414C.toInt())
        handle.setBackground(hd)
        val hlp = LinearLayout.LayoutParams(dp(c, 40f), dp(c, 4f))
        hlp.gravity = Gravity.CENTER_HORIZONTAL
        hlp.bottomMargin = dp(c, 14f)
        handle.setLayoutParams(hlp)
        root.addView(handle)

        if (!TextUtils.isEmpty(title)) {
            val titleRow = row(c)
            val t = cardTitle(c, title ?: "")
            t.setTextSize(16.5f)
            t.setLayoutParams(LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            titleRow.addView(t)
            val close = text(c, "\u2715", 15f, TEXT_DIM)
            close.setGravity(Gravity.CENTER)
            close.setPadding(dp(c, 12f), dp(c, 2f), dp(c, 2f), dp(c, 6f))
            close.setClickable(true)
            close.setBackground(ripple(0x22FFFFFF, solid(0x00000000, 999f, c)))
            close.setOnClickListener { _ ->
                d.dismiss()
            }
            titleRow.addView(close)
            val trlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            trlp.bottomMargin = dp(c, 14f)
            titleRow.setLayoutParams(trlp)
            root.addView(titleRow)
        }

        if (content != null) {
            val sv = ScrollView(c)
            sv.addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT))
            sv.setVerticalScrollBarEnabled(true)
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS)
            root.addView(sv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT))
            val cap = (c.resources.displayMetrics.heightPixels * 0.62f).toInt()
            d.setOnShowListener { _ ->
                val h = sv.height
                if (h > cap) {
                    val lp = sv.layoutParams as LinearLayout.LayoutParams
                    lp.height = cap
                    sv.setLayoutParams(lp)
                }
            }
        }

        if (footer != null) {
            val flp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            flp.topMargin = dp(c, 12f)
            root.addView(footer, flp)
        }

        d.setContentView(root)
        d.setCanceledOnTouchOutside(true)
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
            w.setLayout(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            val attrs = w.attributes
            attrs.dimAmount = 0.6f
            w.setAttributes(attrs)
        }
        return d
    }

    private fun sheetBackground(c: Context): Drawable {
        val d = GradientDrawable()
        d.setShape(GradientDrawable.RECTANGLE)
        d.setColor(SURFACE)
        val r = dp(c, CARD_RADIUS).toFloat()
        d.setCornerRadii(floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
        d.setStroke(Math.max(1, dp(c, 1f)), STROKE)
        return d
    }

    @JvmStatic
    fun sheetItem(c: Context, label: String, sub: String?, checked: Boolean,
                  l: View.OnClickListener): LinearLayout {
        val rowView = row(c)
        rowView.setBackground(ripple(0x18FFFFFF, solid(if (checked) 0xFF232A33.toInt() else SURFACE_2, ROW_RADIUS, c)))
        rowView.setPadding(dp(c, 14f), dp(c, 12f), dp(c, 14f), dp(c, 12f))
        rowView.setClickable(true)
        rowView.setFocusable(true)
        rowView.setOnClickListener(l)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(c, 8f)
        rowView.setLayoutParams(lp)

        val col = column(c)
        col.setLayoutParams(LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val t = text(c, label, 14.5f, if (checked) ACCENT else TEXT)
        t.setTypeface(SANS_MED)
        col.addView(t)
        if (!TextUtils.isEmpty(sub)) {
            val s = text(c, sub ?: "", 12f, TEXT_DIM)
            s.setPadding(0, dp(c, 3f), 0, 0)
            col.addView(s)
        }
        rowView.addView(col)

        if (checked) {
            val tick = text(c, "\u2713", 15f, ACCENT)
            tick.setTypeface(SANS_MED)
            tick.setPadding(dp(c, 10f), 0, 0, 0)
            rowView.addView(tick)
        }
        return rowView
    }
}
