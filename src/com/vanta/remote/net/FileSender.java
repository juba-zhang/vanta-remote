package com.vanta.remote.net;

import java.io.IOException;
import java.io.InputStream;

/**
 * 控制端 -> 被控端 的文件推送。
 *
 * 纯 Java、无 Android 依赖，桌面测试客户端也能复用同一份实现。
 * 分块大小 48 KB，单帧远小于 Proto.MAX_FRAME。
 */
public final class FileSender {

    public static final int CHUNK = 48 * 1024;

    public interface Listener {
        void onProgress(String name, long sent, long total);

        void onDone(String name, boolean ok, String msg);
    }

    private FileSender() {
    }

    /**
     * @param name  传给被控端的文件名
     * @param in    数据源（调用方负责关闭）
     * @param size  预期总长度（未知时传 -1）
     */
    public static boolean send(Link link, String name, InputStream in, long size, Listener l) {
        long sent = 0;
        try {
            Link.W begin = new Link.W();
            begin.utf(name).l(size);
            link.send(Proto.T_FILE_BEGIN, begin.toByteArray());

            byte[] buf = new byte[CHUNK];
            int n;
            long lastReport = 0;
            while ((n = in.read(buf)) > 0) {
                Link.W chunk = new Link.W();
                chunk.bytes(trim(buf, n));
                link.send(Proto.T_FILE_CHUNK, chunk.toByteArray());
                sent += n;
                if (size > 0) {
                    long pct = sent * 100 / size;
                    if (pct >= lastReport + 5) {
                        lastReport = pct;
                        if (l != null) l.onProgress(name, sent, size);
                    }
                }
            }
            link.send(Proto.T_FILE_END, new byte[0]);
            if (l != null) l.onDone(name, true, sent + " 字节");
            return true;
        } catch (Throwable t) {
            if (l != null) l.onDone(name, false, String.valueOf(t));
            return false;
        }
    }

    private static byte[] trim(byte[] buf, int n) {
        if (n == buf.length) return buf;
        byte[] r = new byte[n];
        System.arraycopy(buf, 0, r, 0, n);
        return r;
    }
}
