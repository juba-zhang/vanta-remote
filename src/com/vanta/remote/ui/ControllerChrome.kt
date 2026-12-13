package com.vanta.remote.ui

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 控制端悬浮工具层（对齐 UU 远程的手机端布局）：
 * 右侧边缘竖向工具条 + 软键盘面板 + 截屏 + 更多菜单。
 * 所有按钮点一下即生效，不再需要先展开底部大条。
 */
class ControllerChrome(
    private val act: ControllerActivity,
    private val root: FrameLayout,
    private val stage: FrameLayout,
    private val touch: StageTouch
) {

    private val handler = Handler(Looper.getMainLooper())
    private var bar: LinearLayout? = null
    private var mouseBtn: LinearLayout? = null

    private val fadeOut = Runnable { fadeBar(0.35f) }

    fun attach() {
        buildBar()
        touch.attachCursorOverlay()
    }

    /** 连接成功后才显示工具条；未连接时让位给连接面板。 */
    fun setVisible(visible: Boolean) {
        val b = bar ?: return
        b.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            fadeBar(1f)
            handler.removeCallbacks(fadeOut)
            handler.postDelayed(fadeOut, 5000L)
        }
    }

    /* ---------------- 右侧竖向工具条 ---------------- */

    private fun buildBar() {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        val pad = Ui.dp(act, 5f)
        col.setPadding(pad, pad, pad, pad)
        col.background = Ui.stroked(0xB310141A.toInt(), 0x22F3EFE6, 1f, 20f, act)
        col.visibility = View.GONE

        col.addView(toolButton("\u2328", "键盘", 0xE6F3EFE6.toInt()) { showKeyboard() })
        val mb = toolButton("\u27A4", "鼠标", 0xB8F3EFE6.toInt()) { toggleMouse() }
        mouseBtn = mb
        col.addView(mb)
        col.addView(toolButton("\u2922", "适应", 0xB8F3EFE6.toInt()) {
            touch.resetZoom()
            act.toastOnUi("已适应屏幕")
        })
        col.addView(toolButton("\u29C9", "截屏", 0xB8F3EFE6.toInt()) { screenshot() })
        col.addView(toolButton("\uD83C\uDFA4", "语音", 0xB8F3EFE6.toInt()) { act.toggleMic() })
        col.addView(toolButton("\u22EF", "更多", 0xB8F3EFE6.toInt()) { act.showMoreSheet() })
        col.addView(toolButton("\u23FB", "断开", 0xE8FF7A7A.toInt()) { act.disconnectAll() })

        val lp = FrameLayout.LayoutParams(
            Ui.dp(act, 58f), FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL)
        lp.rightMargin = Ui.dp(act, 6f)
        root.addView(col, lp)
        bar = col

        col.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    fadeBar(1f)
                    handler.removeCallbacks(fadeOut)
                    handler.postDelayed(fadeOut, 5000L)
                }
                return false
            }
        })
        handler.postDelayed(fadeOut, 5000L)
    }

    private fun fadeBar(alpha: Float) {
        bar?.animate()?.alpha(alpha)?.setDuration(220L)?.start()
    }

    private fun toolButton(glyph: String, label: String, color: Int,
                           click: () -> Unit): LinearLayout {
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val p = Ui.dp(act, 4f)
        box.setPadding(p, Ui.dp(act, 5f), p, Ui.dp(act, 5f))
        box.background = Ui.ripple(0x33FFFFFF, Ui.solid(0x00000000, 14f, act))
        box.isClickable = true
        box.isFocusable = true

        val g = TextView(act)
        g.text = glyph
        g.textSize = 17f
        g.setTextColor(color)
        g.gravity = Gravity.CENTER
        box.addView(g)

        val l = TextView(act)
        l.text = label
        l.textSize = 9.5f
        l.setTextColor(0x99F3EFE6.toInt())
        l.gravity = Gravity.CENTER
        box.addView(l)

        box.setOnClickListener { click() }
        return box
    }

    private fun toggleMouse() {
        touch.pointerMode = !touch.pointerMode
        val on = touch.pointerMode
        mouseBtn?.let {
            (it.getChildAt(0) as TextView).setTextColor(if (on) Ui.ACCENT else 0xB8F3EFE6.toInt())
            (it.getChildAt(1) as TextView).text = if (on) "触控" else "鼠标"
        }
        act.toastOnUi(if (on) "鼠标指针：单指移动光标，轻点=单击" else "触控模式")
    }

    /* ---------------- 软键盘面板 ---------------- */

    private fun showKeyboard() {
        val box = Ui.column(act)

        val input = Ui.input(act, "在这里输入，直接上屏到被控端")
        input.setSingleLine(false)
        input.setMinLines(1)
        input.isFocusableInTouchMode = true
        box.addView(input, Ui.lpMatchWrap())

        // 增量同步：新增字符发 T_TEXT，删掉的发 DEL 键
        input.addTextChangedListener(object : TextWatcher {
            private var last = ""
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val cur = s?.toString() ?: ""
                if (cur == last) return
                val common = commonPrefix(cur, last)
                if (cur.length > common) act.chromeText(cur.substring(common))
                if (last.length > common) act.chromeBackspace(last.length - common)
                last = cur
            }
        })

        val keys = Ui.column(act)
        val gap = Ui.dp(act, 6f)
        var ctrl = false
        var alt = false
        var shift = false
        fun modOn(code: Int): Boolean = when (code) {
            -1 -> ctrl
            -2 -> alt
            -3 -> shift
            else -> false
        }
        val modViews = HashMap<Int, TextView>()
        fun paintMods() {
            for ((code, v) in modViews) {
                val on = modOn(code)
                v.setTextColor(if (on) 0xFF131720.toInt() else Ui.TEXT_DIM)
                v.background = if (on) Ui.solid(Ui.ACCENT, 12f, act) else Ui.ripple(0x33FFFFFF,
                    Ui.stroked(0x14FFFFFF, 0x22F3EFE6, 1f, 12f, act))
            }
        }
        fun fire(code: Int) {
            val mods = ArrayList<Int>()
            if (ctrl) mods.add(113)
            if (alt) mods.add(57)
            if (shift) mods.add(59)
            if (mods.isEmpty()) {
                act.chromeKey(code)
            } else {
                act.chromeKeyCombo(mods.toIntArray(), code)
                ctrl = false
                alt = false
                shift = false
                paintMods()
            }
        }
        val rows = arrayOf(
            arrayOf("Esc" to 111, "Tab" to 61, "Ctrl" to -1, "Alt" to -2, "Shift" to -3, "Win" to 117),
            arrayOf("\u2190" to 21, "\u2191" to 19, "\u2193" to 20, "\u2192" to 22, "Enter" to 66, "Del" to 67),
            arrayOf("Home" to 122, "End" to 123, "PgUp" to 92, "PgDn" to 93, "\u232B" to 67, "空格" to 62))
        for ((idx, row) in rows.withIndex()) {
            val r = keyRow(row, { fire(it) }, { code, v ->
                when (code) {
                    -1 -> ctrl = !ctrl
                    -2 -> alt = !alt
                    -3 -> shift = !shift
                }
                modViews[code] = v
                paintMods()
            })
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (idx > 0) lp.topMargin = gap
            keys.addView(r, lp)
        }
        val klp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        klp.topMargin = Ui.dp(act, 10f)
        box.addView(keys, klp)
        val hint = Ui.text(act, "Ctrl / Alt / Shift 点亮后再点键即为组合键，按一次自动松开", 11.5f, Ui.TEXT_FAINT)
        hint.setPadding(0, Ui.dp(act, 8f), 0, 0)
        box.addView(hint, Ui.lpMatchWrap())

        Ui.sheet(act, "键盘", box).show()
        input.requestFocus()
        act.showIme(input)
    }

    private fun commonPrefix(a: String, b: String): Int {
        val n = Math.min(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun keyRow(items: Array<Pair<String, Int>>, onKey: (Int) -> Unit,
                       onMod: (Int, TextView) -> Unit): LinearLayout {
        val r = Ui.row(act)
        for ((label, code) in items) {
            val t = TextView(act)
            t.text = label
            t.textSize = 12.5f
            t.setTextColor(if (code < 0) Ui.TEXT_DIM else Ui.TEXT)
            t.gravity = Gravity.CENTER
            t.typeface = Ui.MONO
            t.background = Ui.ripple(0x33FFFFFF,
                Ui.stroked(0x14FFFFFF, 0x22F3EFE6, 1f, 12f, act))
            val lp = LinearLayout.LayoutParams(0, Ui.dp(act, 42f), 1f)
            lp.rightMargin = Ui.dp(act, 5f)
            t.layoutParams = lp
            t.isClickable = true
            if (code >= 0) {
                t.setOnClickListener { onKey(code) }
            } else {
                t.setOnClickListener { onMod(code, t) }
            }
            r.addView(t)
        }
        return r
    }

    /* ---------------- 截屏 ---------------- */

    private fun screenshot() {
        val jv = act.chromeJpeg()
        if (jv != null && jv.visibility == View.VISIBLE) {
            val bmp = Bitmap.createBitmap(
                Math.max(1, jv.width), Math.max(1, jv.height), Bitmap.Config.ARGB_8888)
            jv.draw(Canvas(bmp))
            save(bmp)
            return
        }
        val sv = act.chromeSurface()
        if (sv.width <= 0 || sv.height <= 0) {
            act.toastOnUi("画面尚未就绪")
            return
        }
        if (Build.VERSION.SDK_INT < 24) {
            act.toastOnUi("系统版本过低，无法截屏")
            return
        }
        val bmp = Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(sv, bmp, { result ->
            if (result == android.view.PixelCopy.SUCCESS) {
                save(bmp)
            } else {
                act.toastOnUi("截屏失败（" + result + "）")
            }
        }, handler)
    }

    private fun save(bmp: Bitmap) {
        try {
            val name = "VANTA_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues()
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name)
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                cv.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/VANTA")
                val uri = act.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                if (uri == null) {
                    act.toastOnUi("保存失败")
                    return
                }
                act.contentResolver.openOutputStream(uri)?.use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                act.toastOnUi("已保存到相册 Pictures/VANTA")
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_PICTURES), "VANTA")
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, name)
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                act.toastOnUi("已保存 " + f.absolutePath)
            }
        } catch (e: Throwable) {
            act.toastOnUi("保存失败：" + e.message)
        }
    }
}
