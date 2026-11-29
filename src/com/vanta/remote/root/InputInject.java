package com.vanta.remote.root;

import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
/**
 * 真正干活的事件注入器。
 *
 * 通过隐藏 API InputManager.injectInputEvent 注入，需要 root（或 shell）uid。
 * 协议上控制端只发「当前按住的手指快照」，这里做差集，自己合成
 * ACTION_DOWN / POINTER_DOWN / MOVE / POINTER_UP / UP —— 这样即使丢包也不会卡住手势状态。
 */
public final class InputInject {

    /** INJECT_INPUT_EVENT_MODE_ASYNC */
    private static final int MODE_ASYNC = 0;

    private Object inputManager;
    private Method injectMethod;

    /** 按「按下顺序」保存的指针，key=pointerId。LinkedHashMap 保证索引稳定。 */
    private final LinkedHashMap<Integer, float[]> active = new LinkedHashMap<Integer, float[]>();
    private long downTime;

    public InputInject() throws Exception {
        Class<?> cls;
        Object instance;
        try {
            // Android 14+ (API 34) 起改为 InputManagerGlobal，旧的 InputManager.getInstance 可能已不可用
            cls = Class.forName("android.hardware.input.InputManagerGlobal");
            instance = cls.getMethod("getInstance").invoke(null);
        } catch (Throwable t) {
            cls = Class.forName("android.hardware.input.InputManager");
            instance = cls.getMethod("getInstance").invoke(null);
        }
        inputManager = instance;
        injectMethod = cls.getMethod("injectInputEvent", InputEvent.class, int.class);
    }

    /** 当前按住的指针数量。 */
    public int activeCount() {
        return active.size();
    }

    /**
     * 用「快照」更新触摸状态。
     *
     * @param ids 当前按住的所有 pointerId
     * @param xs  对应的 x（屏幕像素）
     * @param ys  对应的 y（屏幕像素）
     */
    public synchronized void touch(int[] ids, float[] xs, float[] ys) {
        try {
            int guard = 0;
            while (guard++ < 24) {
                // 1) 先处理抬起
                Integer removed = firstMissing(ids);
                if (removed != null) {
                    int index = indexOfKey(removed);
                    int count = active.size();
                    int action = (count == 1)
                            ? MotionEvent.ACTION_UP
                            : (MotionEvent.ACTION_POINTER_UP
                            | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT));
                    injectTouch(action);
                    active.remove(removed);
                    if (active.isEmpty()) downTime = 0;
                    continue;
                }
                // 2) 再处理新按下
                int addedIdx = firstNewIndex(ids);
                if (addedIdx >= 0) {
                    int id = ids[addedIdx];
                    boolean first = active.isEmpty();
                    active.put(id, new float[]{xs[addedIdx], ys[addedIdx]});
                    int count = active.size();
                    int index = count - 1;
                    int action;
                    if (first) {
                        downTime = SystemClock.uptimeMillis();
                        action = MotionEvent.ACTION_DOWN;
                    } else {
                        action = MotionEvent.ACTION_POINTER_DOWN
                                | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                    }
                    injectTouch(action);
                    continue;
                }
                // 3) 集合一致 -> 更新坐标并 MOVE
                for (int i = 0; i < ids.length; i++) {
                    float[] p = active.get(ids[i]);
                    if (p != null) {
                        p[0] = xs[i];
                        p[1] = ys[i];
                    }
                }
                if (!active.isEmpty()) injectTouch(MotionEvent.ACTION_MOVE);
                return;
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private Integer firstMissing(int[] ids) {
        for (Integer key : active.keySet()) {
            boolean found = false;
            for (int id : ids) {
                if (id == key) {
                    found = true;
                    break;
                }
            }
            if (!found) return key;
        }
        return null;
    }

    private int firstNewIndex(int[] ids) {
        for (int i = 0; i < ids.length; i++) {
            if (!active.containsKey(ids[i])) return i;
        }
        return -1;
    }

    private int indexOfKey(int key) {
        int i = 0;
        for (Integer k : active.keySet()) {
            if (k == key) return i;
            i++;
        }
        return 0;
    }

    private void injectTouch(int action) throws Exception {
        int count = active.size();
        if (count <= 0) return;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        int i = 0;
        for (Map.Entry<Integer, float[]> e : active.entrySet()) {
            MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
            pp.id = e.getKey();
            pp.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = pp;
            MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
            pc.x = e.getValue()[0];
            pc.y = e.getValue()[1];
            pc.pressure = 1f;
            pc.size = 1f;
            coords[i] = pc;
            i++;
        }
        long now = SystemClock.uptimeMillis();
        if (downTime == 0) downTime = now;
        MotionEvent ev = MotionEvent.obtain(downTime, now, action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            injectMethod.invoke(inputManager, ev, MODE_ASYNC);
        } finally {
            ev.recycle();
        }
    }

    public synchronized void key(int keyCode, int action) {
        try {
            long now = SystemClock.uptimeMillis();
            KeyEvent ev = new KeyEvent(now, now, action, keyCode, 0);
            ev.setSource(InputDevice.SOURCE_KEYBOARD);
            injectMethod.invoke(inputManager, ev, MODE_ASYNC);
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    public synchronized void tapKey(int keyCode) {
        key(keyCode, KeyEvent.ACTION_DOWN);
        key(keyCode, KeyEvent.ACTION_UP);
    }

    /** 注入纯 ASCII 文本（走系统的 input 命令，root 下可用）。 */
    public synchronized boolean text(String s) {
        if (s == null || s.length() == 0) return false;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) return false;
        }
        try {
            String escaped = s.replace(" ", "%s")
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
                    .replace("$", "\\$");
            Process p = new ProcessBuilder("sh", "-c", "input text '" + escaped + "'")
                    .redirectErrorStream(true).start();
            p.waitFor();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 释放所有按住的指针，防止会话结束时卡住触摸。 */
    public synchronized void releaseAll() {
        try {
            if (active.isEmpty()) return;
            List<Integer> ids = new ArrayList<Integer>(active.keySet());
            for (int i = ids.size() - 1; i >= 0; i--) {
                int id = ids.get(i);
                int index = indexOfKey(id);
                int count = active.size();
                int action = (count == 1)
                        ? MotionEvent.ACTION_UP
                        : (MotionEvent.ACTION_POINTER_UP
                        | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT));
                injectTouch(action);
                active.remove(id);
            }
            downTime = 0;
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
