package com.vanta.remote.ui;

import android.app.Activity;
import android.widget.Toast;

/**
 * 「二级返回」：第一次返回只提示，短时间内再按一次才执行动作。
 *
 * 远程控制类界面最怕误触返回直接把会话断掉，所以：
 *   - 控制画面：第一次返回收起工具条，第二次提示，第三次才断开退出；
 *   - 首页：第一次返回提示，第二次才退出。
 */
public final class BackTwice {

    /** 两次返回之间的有效窗口 */
    private static final long WINDOW_MS = 4000;

    private long lastAt;

    public void reset() {
        lastAt = 0;
    }

    /**
     * 记一次返回。
     *
     * @return true 表示已确认，调用方可以执行退出/断开动作
     */
    public boolean confirm(Activity act, String hint) {
        long now = System.currentTimeMillis();
        if (now - lastAt <= WINDOW_MS) {
            lastAt = 0;
            return true;
        }
        lastAt = now;
        Toast.makeText(act, hint, Toast.LENGTH_SHORT).show();
        return false;
    }

    /** 用于界面状态变化时取消计数（例如重新展开工具条）。 */
    public boolean armed() {
        return lastAt != 0 && System.currentTimeMillis() - lastAt <= WINDOW_MS;
    }
}
