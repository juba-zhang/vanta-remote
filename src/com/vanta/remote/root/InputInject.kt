package com.vanta.remote.root

import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * 真正干活的事件注入器。
 *
 * 通过隐藏 API InputManager.injectInputEvent 注入，需要 root（或 shell）uid。
 * 协议上控制端只发「当前按住的手指快照」，这里做差集，自己合成
 * ACTION_DOWN / POINTER_DOWN / MOVE / POINTER_UP / UP —— 这样即使丢包也不会卡住手势状态。
 */
class InputInject @Throws(Exception::class) constructor() {

    private val inputManager: Any
    private val injectMethod: Method

    /** 按「按下顺序」保存的指针，key=pointerId。LinkedHashMap 保证索引稳定。 */
    private val active = LinkedHashMap<Int, FloatArray>()
    private var downTime = 0L

    init {
        val resolved = try {
            // Android 14+ (API 34) 起改为 InputManagerGlobal，旧的 InputManager.getInstance 可能已不可用
            val cls = Class.forName("android.hardware.input.InputManagerGlobal")
            cls to cls.getMethod("getInstance").invoke(null)
        } catch (t: Throwable) {
            val cls = Class.forName("android.hardware.input.InputManager")
            cls to cls.getMethod("getInstance").invoke(null)
        }
        inputManager = resolved.second
        injectMethod = resolved.first.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java)
    }

    /** 当前按住的指针数量。 */
    fun activeCount(): Int {
        return active.size
    }

    /**
     * 用「快照」更新触摸状态。
     *
     * @param ids 当前按住的所有 pointerId
     * @param xs  对应的 x（屏幕像素）
     * @param ys  对应的 y（屏幕像素）
     */
    @Synchronized
    fun touch(ids: IntArray, xs: FloatArray, ys: FloatArray) {
        try {
            var guard = 0
            while (guard++ < 24) {
                // 1) 先处理抬起
                val removed = firstMissing(ids)
                if (removed != null) {
                    val index = indexOfKey(removed)
                    val count = active.size
                    val action = if (count == 1)
                        MotionEvent.ACTION_UP
                    else
                        (MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                    injectTouch(action)
                    active.remove(removed)
                    if (active.isEmpty()) downTime = 0
                    continue
                }
                // 2) 再处理新按下
                val addedIdx = firstNewIndex(ids)
                if (addedIdx >= 0) {
                    val id = ids[addedIdx]
                    val first = active.isEmpty()
                    active[id] = floatArrayOf(xs[addedIdx], ys[addedIdx])
                    val count = active.size
                    val index = count - 1
                    val action: Int
                    if (first) {
                        downTime = android.os.SystemClock.uptimeMillis()
                        action = MotionEvent.ACTION_DOWN
                    } else {
                        action = MotionEvent.ACTION_POINTER_DOWN or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    }
                    injectTouch(action)
                    continue
                }
                // 3) 集合一致 -> 更新坐标并 MOVE
                for (i in ids.indices) {
                    val p = active[ids[i]]
                    if (p != null) {
                        p[0] = xs[i]
                        p[1] = ys[i]
                    }
                }
                if (active.isNotEmpty()) injectTouch(MotionEvent.ACTION_MOVE)
                return
            }
        } catch (t: Throwable) {
            t.printStackTrace()
        }
    }

    private fun firstMissing(ids: IntArray): Int? {
        for (key in active.keys) {
            var found = false
            for (id in ids) {
                if (id == key) {
                    found = true
                    break
                }
            }
            if (!found) return key
        }
        return null
    }

    private fun firstNewIndex(ids: IntArray): Int {
        for (i in ids.indices) {
            if (!active.containsKey(ids[i])) return i
        }
        return -1
    }

    private fun indexOfKey(key: Int): Int {
        var i = 0
        for (k in active.keys) {
            if (k == key) return i
            i++
        }
        return 0
    }

    private fun injectTouch(action: Int) {
        val count = active.size
        if (count <= 0) return
        val props = Array(count) { MotionEvent.PointerProperties() }
        val coords = Array(count) { MotionEvent.PointerCoords() }
        var i = 0
        for (e in active.entries) {
            val pp = props[i]
            pp.id = e.key
            pp.toolType = MotionEvent.TOOL_TYPE_FINGER
            val pc = coords[i]
            pc.x = e.value[0]
            pc.y = e.value[1]
            pc.pressure = 1f
            pc.size = 1f
            i++
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (downTime == 0L) downTime = now
        val ev = MotionEvent.obtain(
            downTime, now, action, count, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            injectMethod.invoke(inputManager, ev, MODE_ASYNC)
        } finally {
            ev.recycle()
        }
    }

    @Synchronized
    fun key(keyCode: Int, action: Int) {
        try {
            val now = android.os.SystemClock.uptimeMillis()
            val ev = KeyEvent(now, now, action, keyCode, 0)
            ev.source = InputDevice.SOURCE_KEYBOARD
            injectMethod.invoke(inputManager, ev, MODE_ASYNC)
        } catch (t: Throwable) {
            t.printStackTrace()
        }
    }

    @Synchronized
    fun tapKey(keyCode: Int) {
        key(keyCode, KeyEvent.ACTION_DOWN)
        key(keyCode, KeyEvent.ACTION_UP)
    }

    /** 注入纯 ASCII 文本（走系统的 input 命令，root 下可用）。 */
    @Synchronized
    fun text(s: String?): Boolean {
        if (s == null || s.isEmpty()) return false
        for (i in 0 until s.length) {
            if (s[i].code > 127) return false
        }
        try {
            val escaped = s.replace(" ", "%s")
                .replace("'", "\\'")
                .replace("\"", "\\\"")
                .replace("(", "\\(")
                .replace(")", "\\)")
                .replace("&", "\\&")
                .replace("<", "\\<")
                .replace(">", "\\>")
                .replace("|", "\\|")
                .replace(";", "\\;")
                .replace("*", "\\*")
                .replace("?", "\\?")
                .replace("`", "\\`")
                .replace("\$", "\\\$")
            val p = ProcessBuilder("sh", "-c", "input text '" + escaped + "'")
                .redirectErrorStream(true).start()
            p.waitFor()
            return true
        } catch (t: Throwable) {
            return false
        }
    }

    /** 释放所有按住的指针，防止会话结束时卡住触摸。 */
    @Synchronized
    fun releaseAll() {
        try {
            if (active.isEmpty()) return
            val ids = ArrayList(active.keys)
            for (i in ids.indices.reversed()) {
                val id = ids[i]
                val index = indexOfKey(id)
                val count = active.size
                val action = if (count == 1)
                    MotionEvent.ACTION_UP
                else
                    (MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                injectTouch(action)
                active.remove(id)
            }
            downTime = 0
        } catch (t: Throwable) {
            t.printStackTrace()
        }
    }

    private companion object {
        /** INJECT_INPUT_EVENT_MODE_ASYNC */
        const val MODE_ASYNC = 0
    }
}
