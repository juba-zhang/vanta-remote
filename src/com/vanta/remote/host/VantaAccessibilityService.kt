package com.vanta.remote.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 免 root、免 ADB 的注入通道：用无障碍手势在「本机」模拟触摸/滑动/按键。
 *
 * 用法：被控端在系统设置里手动开启一次「VANTA 免 root 控制」，
 * 之后 Injector 在拿不到 root 代理时会自动改走这里（见 Injector.start）。
 *
 * 限制（无障碍本身的边界，不是实现缺陷）：
 *  - 只能模拟手势与部分系统动作，不能像 root 那样做多指持续按住 + 中途改速；
 *    这里按「一次滑动在抬手时提交」处理，长按/拖动会有一次抬手后的延迟；
 *  - 电源键、亮屏等系统级按键无法注入；
 *  - 音量/媒体键走 AudioManager，不需要系统权限。
 */
class VantaAccessibilityService : AccessibilityService() {

    // ---- 当前手势累积状态（所有回调都在主线程，无需加锁） ----
    private val ids = ArrayList<Int>()
    private val paths = ArrayList<Path>()
    private val lastX = ArrayList<Float>()
    private val lastY = ArrayList<Float>()
    private var gestureStart = 0L
    private var gestureDown = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        live = this
        HostCore.log("无障碍注入通道已连接（免 root / 免 ADB）")
    }

    override fun onDestroy() {
        if (live === this) live = null
        super.onDestroy()
    }

    override fun onInterrupt() {
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 不需要监听界面事件，只用来做注入
    }

    /* ------------------------------ 对外注入 ------------------------------ */

    /** 单击：等价于一次短按。 */
    fun tap(x: Float, y: Float) {
        val p = Path()
        p.moveTo(x, y)
        p.lineTo(x + 0.6f, y + 0.6f)
        dispatch(listOf(p), 50L)
    }

    /** 滑动：从 (x1,y1) 拖到 (x2,y2)，durMs 为总时长。 */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long) {
        val p = Path()
        p.moveTo(x1, y1)
        p.lineTo(x2, y2)
        dispatch(listOf(p), Math.max(40L, Math.min(1500L, durMs)))
    }

    /**
     * 触摸快照流。收到为空表示所有手指抬起，此时把累积的轨迹一次性提交。
     * 控制端每帧都会发快照，所以这里不立即提交，避免产生大量 40ms 的碎手势。
     */
    fun touch(pid: IntArray, xs: FloatArray, ys: FloatArray) {
        if (pid.isEmpty()) {
            if (gestureDown) {
                gestureDown = false
                val dur = Math.max(40L, Math.min(1200L, System.currentTimeMillis() - gestureStart))
                val list = ArrayList<Path>(paths.size)
                for (i in paths.indices) list.add(paths[i])
                dispatch(list, dur)
                resetGesture()
            }
            return
        }
        if (!gestureDown) {
            gestureDown = true
            gestureStart = System.currentTimeMillis()
        }
        for (i in pid.indices) {
            val at = indexOf(pid[i])
            if (at < 0) {
                val p = Path()
                p.moveTo(xs[i], ys[i])
                p.lineTo(xs[i] + 0.6f, ys[i] + 0.6f)
                ids.add(pid[i])
                paths.add(p)
                lastX.add(xs[i])
                lastY.add(ys[i])
            } else {
                val p = paths[at]
                p.lineTo(xs[i], ys[i])
                lastX[at] = xs[i]
                lastY[at] = ys[i]
            }
        }
        // 中途抬起的手指：把它的轨迹收尾，交给下一次提交
        var i = ids.size - 1
        while (i >= 0) {
            if (indexOfIn(pid, ids[i]) < 0) {
                paths[i].lineTo(lastX[i], lastY[i])
            }
            i--
        }
    }

    /** 按键注入。action：0 按下 / 1 抬起；只处理按下，避免重复触发。 */
    fun key(keyCode: Int, action: Int) {
        if (action != 0) return
        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyEvent.KEYCODE_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyEvent.KEYCODE_APP_SWITCH -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            KeyEvent.KEYCODE_VOLUME_UP -> volume(AudioManager.ADJUST_RAISE)
            KeyEvent.KEYCODE_VOLUME_DOWN -> volume(AudioManager.ADJUST_LOWER)
            KeyEvent.KEYCODE_MUTE -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> media(keyCode)
            else -> HostCore.log("无障碍模式不支持该系统按键: " + keyCode)
        }
    }

    /** 往当前输入框写字；返回 false 表示拿不到可编辑焦点，调用方应改走剪贴板粘贴。 */
    fun text(s: String?): Boolean {
        if (s == null || s.isEmpty()) return true
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = android.os.Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s)
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        node.recycle()
        return ok
    }

    /** 粘贴：等同长按输入框选「粘贴」。 */
    fun paste(): Boolean {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        node.recycle()
        return ok
    }

    /* ------------------------------ 内部 ------------------------------ */

    private fun volume(dir: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        } catch (_: Throwable) {
        }
    }

    private fun media(keyCode: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (_: Throwable) {
        }
    }

    private fun dispatch(list: List<Path>, durMs: Long) {
        if (Build.VERSION.SDK_INT < 24) return
        try {
            val b = GestureDescription.Builder()
            for (p in list) b.addStroke(GestureDescription.StrokeDescription(p, 0L, durMs))
            dispatchGesture(b.build(), null, null)
        } catch (t: Throwable) {
            HostCore.log("无障碍手势注入失败: " + t.message)
            resetGesture()
        }
    }

    private fun resetGesture() {
        ids.clear()
        paths.clear()
        lastX.clear()
        lastY.clear()
    }

    private fun indexOf(id: Int): Int {
        for (i in ids.indices) if (ids[i] == id) return i
        return -1
    }

    private fun indexOfIn(arr: IntArray, id: Int): Int {
        for (i in arr.indices) if (arr[i] == id) return i
        return -1
    }

    companion object {

        /** 当前已连接的服务实例；没开无障碍时为 null。 */
        @Volatile
        @JvmStatic
        var live: VantaAccessibilityService? = null
            private set

        fun connected(): Boolean = live != null

        /** 是否在系统设置里启用了本服务（用于界面提示，不代表已连上）。 */
        @JvmStatic
        fun isEnabled(ctx: Context): Boolean {
            if (live != null) return true
            try {
                val cls = ctx.packageName + "/" + VantaAccessibilityService::class.java.name
                val flat = Settings.Secure.getString(ctx.contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
                return flat.split(":").any { it.equals(cls, ignoreCase = true) || it.endsWith("/.host.VantaAccessibilityService") }
            } catch (_: Throwable) {
                return false
            }
        }

        /** 跳到系统无障碍设置页，让用户手动打开本服务。 */
        @JvmStatic
        fun openSettings(ctx: Context) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
            }
        }
    }
}
