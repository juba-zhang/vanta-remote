package com.vanta.remote.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.vanta.remote.net.Link
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 控制端画面视口：负责缩放/平移、触控回传、鼠标指针模式，以及把双击/多指手势
 * 翻译成系统按键（返回/桌面/最近任务）。
 *
 * 坐标模型：
 *   root（整屏）→ stage（承载画面，可 scale/translate）→ surface（视频等比尺寸）
 *   屏幕上某点先反变换回 stage 本地，再按 fit 比例换算成远端视频像素。
 */
class StageTouch(
    private val ctx: Context,
    private val root: FrameLayout,
    private val stage: FrameLayout,
    private val queue: (ByteArray, Boolean) -> Unit,
    private val isLive: () -> Boolean,
    private val sendKey: (Int) -> Unit
) {

    private val handler = Handler(Looper.getMainLooper())

    var videoW = 0
        private set
    var videoH = 0
        private set

    /** 远端视频尺寸变化时调用，重新计算基础矩形。 */
    fun setVideoSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        videoW = w
        videoH = h
        applyTransform()
    }

    /* ---------------- 视口变换 ---------------- */

    var scale = 1f
        private set
    private var tx = 0f
    private var ty = 0f

    /** 鼠标指针模式：单指相对移动光标，点击=左键。 */
    var pointerMode = false
        set(v) {
            field = v
            cursor.visibility = if (v) View.VISIBLE else View.GONE
            if (v) resetCursor()
            applyTransform()
        }

    fun isZoomed(): Boolean = scale > 1.01f

    fun resetZoom() {
        scale = 1f
        tx = 0f
        ty = 0f
        applyTransform()
    }

    fun zoomBy(factor: Float) {
        val next = (scale * factor).coerceIn(1f, MAX_SCALE)
        zoomAt(root.width / 2f, root.height / 2f, next)
    }

    private fun zoomAt(cx: Float, cy: Float, target: Float) {
        val s0 = scale
        val s1 = target.coerceIn(1f, MAX_SCALE)
        if (abs(s1 - s0) < 0.001f) return
        // 保持 (cx,cy) 所指的视频点不动
        val p = screenToStage(cx, cy, s0)
        scale = s1
        // 求新的平移，使 stage 点 p 仍落在 (cx,cy)
        val pcx = root.width / 2f
        val pcy = root.height / 2f
        tx = cx - pcx - (p.first - pcx) * s1
        ty = cy - pcy - (p.second - pcy) * s1
        clampPan()
        applyTransform()
    }

    private fun screenToStage(x: Float, y: Float, s: Float): Pair<Float, Float> {
        val pcx = root.width / 2f
        val pcy = root.height / 2f
        return Pair((x - tx - pcx) / s + pcx, (y - ty - pcy) / s + pcy)
    }

    private fun clampPan() {
        val maxX = max(0f, root.width * (scale - 1f) / 2f)
        val maxY = max(0f, root.height * (scale - 1f) / 2f)
        tx = tx.coerceIn(-maxX, maxX)
        ty = ty.coerceIn(-maxY, maxY)
    }

    private fun applyTransform() {
        stage.scaleX = scale
        stage.scaleY = scale
        stage.translationX = tx
        stage.translationY = ty
        if (!pointerMode) cursor.visibility = View.GONE
    }

    private fun baseRect(): FloatArray {
        val cw = root.width
        val ch = root.height
        if (cw <= 0 || ch <= 0 || videoW <= 0 || videoH <= 0) return floatArrayOf(0f, 0f, 0f, 0f)
        val fit = min(cw / videoW.toFloat(), ch / videoH.toFloat())
        val bw = videoW * fit
        val bh = videoH * fit
        return floatArrayOf((cw - bw) / 2f, (ch - bh) / 2f, bw, bh)
    }

    /** 屏幕坐标 → 远端视频像素；落在画面外返回 null。 */
    private fun toVideo(x: Float, y: Float): Pair<Float, Float>? {
        val r = baseRect()
        if (r[2] <= 0f) return null
        val p = screenToStage(x, y, scale)
        val fx = (p.first - r[0]) / r[2]
        val fy = (p.second - r[1]) / r[3]
        if (fx < -0.02f || fx > 1.02f || fy < -0.02f || fy > 1.02f) return null
        return Pair(fx * videoW, fy * videoH)
    }

    /* ---------------- 鼠标指针 ---------------- */

    private val cursor: ImageView = ImageView(ctx).apply {
        setImageDrawable(cursorDrawable())
        visibility = View.GONE
        isClickable = false
    }
    private var cursorX = 0f
    private var cursorY = 0f

    private fun cursorDrawable() = Ui.stroked(0x66FFFFFF, 0xFFFFFFFF.toInt(), 1.5f, 18f, ctx)

    fun attachCursorOverlay() {
        val size = Ui.dp(ctx, 26f)
        val lp = FrameLayout.LayoutParams(size, size)
        root.addView(cursor, lp)
        root.post {
            resetCursor()
            cursor.visibility = if (pointerMode) View.VISIBLE else View.GONE
        }
    }

    private fun resetCursor() {
        cursorX = root.width / 2f
        cursorY = root.height / 2f
        moveCursorView()
    }

    private fun moveCursorView() {
        cursor.translationX = cursorX - cursor.width / 2f
        cursor.translationY = cursorY - cursor.height / 2f
        cursor.bringToFront()
    }

    private fun moveCursorBy(dx: Float, dy: Float) {
        cursorX = (cursorX + dx).coerceIn(0f, root.width.toFloat())
        cursorY = (cursorY + dy).coerceIn(0f, root.height.toFloat())
        moveCursorView()
    }

    /* ---------------- 触摸状态 ---------------- */

    private var mode = MODE_IDLE          // IDLE / FORWARD / ZOOM / MOUSE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var mouseDown = false
    private var pinchStartDist = 0f
    private var pinchStartScale = 1f
    private var twoFingerTaps = 0
    private var lastTwoFingerTapAt = 0L
    private var threeFingerArmed = false
    private var lastTapUpAt = 0L
    private var lastTapX = -9999f
    private var lastTapY = -9999f
    private var threeStartY = 0f

    /** 返回 false 表示这次事件流不归画面处理。 */
    fun onTouch(e: MotionEvent): Boolean {
        if (pointerMode) return onMouseTouch(e)
        return onTouchMode(e)
    }

    /* ---------------- 触控模式 ---------------- */

    private fun onTouchMode(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastTapUpAt < 300L &&
                    abs(e.x - lastTapX) < Ui.dp(ctx, 60f) && abs(e.y - lastTapY) < Ui.dp(ctx, 60f)) {
                    // 双击：已放大则还原，否则以双击点为中心放大一倍
                    lastTapUpAt = 0L
                    if (scale > 1.02f) resetZoom() else zoomAt(e.x, e.y, 2.2f.coerceAtMost(MAX_SCALE))
                    return true
                }
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = false
                mode = MODE_FORWARD
                forward(e)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2) {
                    // 二指：进入缩放/平移，撤销已发给远端的单指按下
                    cancelForward()
                    mode = MODE_ZOOM
                    pinchStartDist = spacing(e)
                    pinchStartScale = scale
                    downX = midX(e); downY = midY(e)
                    moved = false
                } else if (e.pointerCount >= 3) {
                    cancelForward()
                    mode = MODE_ZOOM
                    threeFingerArmed = true
                    threeStartY = midY(e)
                    moved = false
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    MODE_FORWARD -> {
                        if (abs(e.x - downX) > SLOP || abs(e.y - downY) > SLOP) moved = true
                        forward(e)
                    }
                    MODE_ZOOM -> {
                        if (e.pointerCount == 2) {
                            val d = spacing(e)
                            if (pinchStartDist > 1f) {
                                val target = (pinchStartScale * d / pinchStartDist).coerceIn(1f, MAX_SCALE)
                                zoomAt(midX(e), midY(e), target)
                            }
                            val dx = midX(e) - downX
                            val dy = midY(e) - downY
                            downX = midX(e); downY = midY(e)
                            if (abs(dx) > 0.5f || abs(dy) > 0.5f) moved = true
                            if (scale > 1.01f) {
                                tx += dx; ty += dy
                                clampPan()
                                applyTransform()
                            }
                        } else if (e.pointerCount >= 3 && threeFingerArmed) {
                            val dy = midY(e) - threeStartY
                            if (dy > Ui.dp(ctx, 40f)) {
                                threeFingerArmed = false
                                sendKey(KEYCODE_APP_SWITCH)
                            }
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.pointerCount == 2 && mode == MODE_ZOOM) {
                    // 二指手势结束时判定「二指双击」
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTwoFingerTapAt < 320L) {
                            twoFingerTaps++
                            lastTwoFingerTapAt = 0L
                        } else {
                            twoFingerTaps = 1
                            lastTwoFingerTapAt = now
                        }
                        if (twoFingerTaps >= 2) {
                            twoFingerTaps = 0
                            sendKey(KEYCODE_BACK)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (mode == MODE_FORWARD) {
                    forward(e)
                    if (!moved) {
                        lastTapUpAt = android.os.SystemClock.uptimeMillis()
                        lastTapX = e.x
                        lastTapY = e.y
                    }
                } else if (mode == MODE_ZOOM && !moved && e.pointerCount == 1 && scale <= 1.01f) {
                    // 二指轻点（未缩放）→ 无动作
                }
                mode = MODE_IDLE
                threeFingerArmed = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mode == MODE_FORWARD) cancelForward()
                mode = MODE_IDLE
                threeFingerArmed = false
                return true
            }
        }
        return true
    }

    private fun spacing(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun midX(e: MotionEvent): Float {
        var s = 0f
        for (i in 0 until e.pointerCount) s += e.getX(i)
        return s / e.pointerCount
    }

    private fun midY(e: MotionEvent): Float {
        var s = 0f
        for (i in 0 until e.pointerCount) s += e.getY(i)
        return s / e.pointerCount
    }

    private fun forward(e: MotionEvent) {
        if (!isLive()) return
        val action = e.actionMasked
        val index = e.actionIndex
        val lifting = action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP
        val pts = ArrayList<FloatArray>()
        for (i in 0 until e.pointerCount) {
            if (lifting && i == index) continue
            val p = toVideo(e.getX(i), e.getY(i)) ?: continue
            pts.add(floatArrayOf(e.getPointerId(i).toFloat(), p.first, p.second))
        }
        if (pts.isEmpty()) {
            // 最后一根手指抬起：必须显式发 n=0，否则被控端会一直保持按下
            queue(Link.W().i(0).toByteArray(), true)
            return
        }
        val w = Link.W()
        w.i(pts.size)
        for (p in pts) w.i(p[0].toInt()).f(p[1]).f(p[2])
        queue(w.toByteArray(), action != MotionEvent.ACTION_MOVE)
    }

    /** 手势接管画面后，先把远端残留的手指全部抬起，避免卡在按下状态。 */
    private fun cancelForward() {
        if (!isLive()) return
        val w = Link.W()
        w.i(0)
        queue(w.toByteArray(), true)
    }

    /* ---------------- 鼠标指针模式 ---------------- */

    private fun onMouseTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                lastX = e.x; lastY = e.y
                moved = false
                mode = MODE_MOUSE
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX
                val dy = e.y - lastY
                lastX = e.x; lastY = e.y
                moveCursorBy(dx * SENSITIVITY, dy * SENSITIVITY)
                if (!moved && (abs(e.x - downX) > SLOP || abs(e.y - downY) > SLOP)) {
                    moved = true
                    // 拖动 = 在光标处按住，之后跟着光标走
                    mouseDown = true
                    sendMouseDown()
                    return true
                }
                if (mouseDown) sendMouseMove()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) {
                    // 轻点 = 左键单击
                    moveCursorBy(e.x - lastX, e.y - lastY)
                    sendMouseDown()
                    handler.postDelayed({ sendMouseUp() }, 40L)
                } else if (mouseDown) {
                    sendMouseUp()
                }
                mouseDown = false
                moved = false
                mode = MODE_IDLE
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 二指按下 = 长按（右键/拖拽起点）
                if (!mouseDown) {
                    moveCursorBy(e.getX(e.actionIndex) - lastX, e.getY(e.actionIndex) - lastY)
                    sendMouseDown()
                    mouseDown = true
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (mouseDown) {
                    sendMouseUp()
                    mouseDown = false
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mouseDown) sendMouseUp()
                mouseDown = false
                moved = false
                mode = MODE_IDLE
                return true
            }
        }
        return true
    }

    private fun sendMouseDown() {
        if (!isLive()) return
        val p = toVideo(cursorX, cursorY) ?: return
        queue(Link.W().i(1).i(0).f(p.first).f(p.second).toByteArray(), true)
    }

    private fun sendMouseMove() {
        if (!isLive()) return
        val p = toVideo(cursorX, cursorY) ?: return
        queue(Link.W().i(1).i(0).f(p.first).f(p.second).toByteArray(), true)
    }

    private fun sendMouseUp() {
        if (!isLive()) return
        queue(Link.W().i(0).toByteArray(), true)
    }

    companion object {
        private const val MODE_IDLE = 0
        private const val MODE_FORWARD = 1
        private const val MODE_ZOOM = 2
        private const val MODE_MOUSE = 3

        private const val MOTION_MOVE = 0
        private const val MOTION_DOWN = 1
        private const val MOTION_UP = 2

        private const val MAX_SCALE = 5f
        private const val SENSITIVITY = 1.6f
        private const val SLOP = 12f

        const val KEYCODE_BACK = 4
        const val KEYCODE_HOME = 3
        const val KEYCODE_APP_SWITCH = 187
    }
}
