package com.vanta.remote.host;

import android.content.Context;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * App 侧的「根代理通道」。
 *
 * 优先：用 su 拉起 root 子进程（app_process + RootAgent），通过 127.0.0.1 回连，
 *      用它做精确多点触摸、按键、虚拟屏采集（H.264/H.265）、音频采集、文件读取。
 * 兜底：拿不到 root 代理时，触摸退化成 `input tap/swipe`，画面退化成 screenrecord（仅 H.264），
 *      音频与反向拉文件不可用。
 */
public final class Injector {

    public interface Log {
        void log(String s);
    }

    /** 根代理回传的媒体/文件事件。全部在代理读线程上回调，实现方自己切主线程。 */
    public interface Listener {
        void onAgentVideoConfig(int codec, byte[] csd0, byte[] csd1, int width, int height);

        void onAgentVideoFrame(byte[] annexb, long ptsUs, boolean keyframe);

        void onAgentAudioConfig(int sampleRate, int channels, byte[] asc);

        void onAgentAudioFrame(byte[] frame, long ptsUs);

        void onAgentJpegFrame(byte[] jpeg, int width, int height, long ptsUs);

        void onAgentFileList(String path, List<Entry> entries);

        void onAgentPullBegin(String name, long size);

        void onAgentPullChunk(byte[] data);

        void onAgentPullEnd();

        void onAgentPullError(String msg);

        void onAgentLog(String msg);
    }

    /** 文件列表项。 */
    public static final class Entry {
        public final String name;
        public final long size;
        public final boolean dir;

        Entry(String name, long size, boolean dir) {
            this.name = name;
            this.size = size;
            this.dir = dir;
        }
    }

    private static final int KEYCODE_PASTE = 279;

    private final Log log;

    private Process proc;
    private Socket socket;
    private volatile Link link;
    private volatile boolean ready;
    private volatile boolean fallback;
    private volatile boolean closed;
    private volatile Listener listener;

    private Thread reader;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    // ---- 兜底手势状态 ----
    private boolean down;
    private float startX, startY, lastX, lastY;
    private long downAt;

    public Injector(Log log) {
        this.log = log;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isReady() {
        return ready;
    }

    public boolean isFallback() {
        return fallback;
    }

    /** 启动根代理；失败则设置 fallback 并以 false 返回。 */
    public boolean start(Context ctx) {
        ServerSocket ss = null;
        try {
            killStaleAgents();
            String apk = ctx.getPackageCodePath();
            ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            ss.setSoTimeout(25000);
            int port = ss.getLocalPort();
            String cmd = "CLASSPATH=" + apk
                    + " exec app_process /system/bin com.vanta.remote.root.RootAgent " + port;
            proc = RootShell.get().exec(cmd);
            drainErr(proc);
            socket = ss.accept();
            socket.setTcpNoDelay(true);
            Link l = new Link(socket);
            l.setTimeout(8000);
            l.read(); // 代理就绪握手
            l.setTimeout(0);
            link = l;
            ready = true;
            log.log("根代理就绪（root app_process）");
            startReader(l);
            return true;
        } catch (Throwable t) {
            log.log("根代理启动失败: " + t + "；触摸退化为 input 命令，画面退化为 screenrecord");
            fallback = true;
            ready = false;
            return false;
        } finally {
            if (ss != null) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void startReader(final Link l) {
        reader = new Thread(new Runnable() {
            @Override
            public void run() {
                readLoop(l);
            }
        }, "fy-agent-read");
        reader.setDaemon(true);
        reader.start();
    }

    private void readLoop(Link l) {
        try {
            while (!closed) {
                Link.Frame f = l.read();
                Link.R r = new Link.R(f.data);
                Listener ls = listener;
                switch (f.type) {
                    case Proto.T_VIDEO_CONFIG: {
                        int codec = r.i();
                        int w = r.i();
                        int h = r.i();
                        r.i(); // rotation，由 App 侧自己取
                        byte[] csd0 = r.bytes();
                        byte[] csd1 = r.bytes();
                        if (ls != null) ls.onAgentVideoConfig(codec, csd0, csd1, w, h);
                        break;
                    }
                    case Proto.T_VIDEO_DATA: {
                        long pts = r.l();
                        int flags = r.i();
                        byte[] au = r.bytes();
                        if (ls != null) ls.onAgentVideoFrame(au, pts, (flags & 1) != 0);
                        break;
                    }
                    case Proto.T_AUDIO_CONFIG: {
                        int sr = r.i();
                        int ch = r.i();
                        byte[] asc = r.bytes();
                        if (ls != null) ls.onAgentAudioConfig(sr, ch, asc);
                        break;
                    }
                    case Proto.T_JPEG_FRAME: {
                        int w = r.i();
                        int h = r.i();
                        long pts = r.l();
                        byte[] jpeg = r.bytes();
                        if (ls != null) ls.onAgentJpegFrame(jpeg, w, h, pts);
                        break;
                    }
                    case Proto.T_AUDIO_DATA: {
                        long pts = r.l();
                        byte[] frame = r.bytes();
                        if (ls != null) ls.onAgentAudioFrame(frame, pts);
                        break;
                    }
                    case Proto.T_FILE_LIST_RESP: {
                        String path = r.utf();
                        int n = r.i();
                        List<Entry> list = new ArrayList<Entry>(n);
                        for (int i = 0; i < n; i++) {
                            String name = r.utf();
                            long size = r.l();
                            boolean dir = (r.i() & 1) != 0;
                            list.add(new Entry(name, size, dir));
                        }
                        if (ls != null) ls.onAgentFileList(path, list);
                        break;
                    }
                    case Proto.T_FILE_PULL_BEGIN: {
                        if (ls != null) ls.onAgentPullBegin(r.utf(), r.l());
                        break;
                    }
                    case Proto.T_FILE_PULL_CHUNK: {
                        // 裸字节块：长度就是帧长
                        if (ls != null) ls.onAgentPullChunk(f.data);
                        break;
                    }
                    case Proto.T_FILE_PULL_END: {
                        if (ls != null) ls.onAgentPullEnd();
                        break;
                    }
                    case Proto.T_FILE_PULL_ERR: {
                        if (ls != null) ls.onAgentPullError(r.utf());
                        break;
                    }
                    case Proto.T_LOG: {
                        if (ls != null) ls.onAgentLog(r.utf());
                        break;
                    }
                    case Proto.T_PONG:
                        break;
                    default:
                        break;
                }
            }
        } catch (Throwable t) {
            if (!closed) {
                ready = false;
                log.log("根代理通道断开: " + t.getMessage());
            }
        }
    }

    private void drainErr(final Process p) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), "UTF-8"));
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.trim().length() > 0) log.log("agent: " + line);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "fy-agent-err");
        t.setDaemon(true);
        t.start();
    }

    private void send(int type, byte[] payload) {
        Link l = link;
        if (l == null) return;
        try {
            l.send(type, payload);
        } catch (IOException e) {
            ready = false;
            fallback = true;
            log.log("根代理通道断开: " + e.getMessage() + "，触摸退化 input 模式");
        }
    }

    /* ---------------- 采集控制 ---------------- */

    /** 让代理开始虚拟屏采集。codec: Proto.CODEC_AVC / CODEC_HEVC。 */
    public boolean startVideo(int codec, int width, int height, int bitrate) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.i(codec).i(width).i(height).i(bitrate);
        send(Proto.T_VIDEO_START, w.toByteArray());
        return true;
    }

    public void stopVideo() {
        if (!ready) return;
        send(Proto.T_VIDEO_STOP, new byte[0]);
    }

    /** 会话中调画质：码率即时生效，分频会重建虚拟屏。 */
    public boolean setQuality(int bitrate, int divisor) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.i(bitrate).i(divisor);
        send(Proto.T_QUALITY, w.toByteArray());
        return true;
    }

    public void requestKeyframe() {
        if (!ready) return;
        send(Proto.T_REQ_KEY, new byte[0]);
    }

    public boolean startAudio(int sampleRate, int channels) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.i(sampleRate).i(channels);
        send(Proto.T_AUDIO_START, w.toByteArray());
        return true;
    }

    /** 让代理开始 JPEG 抓屏（给 PC 客户端这类没有硬件解码能力的对端）。 */
    public boolean startJpeg(int width, int height, int quality, int fps) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.i(width).i(height).i(quality).i(fps);
        send(Proto.T_JPEG_START, w.toByteArray());
        return true;
    }

    public void stopJpeg() {
        if (!ready) return;
        send(Proto.T_JPEG_STOP, new byte[0]);
    }

    public void stopAudio() {
        if (!ready) return;
        send(Proto.T_AUDIO_STOP, new byte[0]);
    }

    /* ---------------- 文件 ---------------- */

    public boolean listFiles(String path) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.utf(path == null ? "" : path);
        send(Proto.T_FILE_LIST_REQ, w.toByteArray());
        return true;
    }

    public boolean pullFile(String path) {
        if (!ready) return false;
        Link.W w = new Link.W();
        w.utf(path == null ? "" : path);
        send(Proto.T_FILE_PULL_REQ, w.toByteArray());
        return true;
    }

    /* ---------------- 输入 ---------------- */

    /** 触摸快照。 */
    public void touch(int[] ids, float[] xs, float[] ys) {
        if (ready) {
            Link.W w = new Link.W();
            w.i(ids.length);
            for (int i = 0; i < ids.length; i++) {
                w.i(ids[i]).f(xs[i]).f(ys[i]);
            }
            send(Proto.T_TOUCH, w.toByteArray());
            return;
        }
        if (fallback) touchFallback(ids, xs, ys);
    }

    private void touchFallback(int[] ids, float[] xs, float[] ys) {
        if (ids.length == 0) {
            if (down) {
                down = false;
                final float x0 = startX, y0 = startY, x1 = lastX, y1 = lastY;
                final boolean moved = Math.abs(x1 - x0) > 10 || Math.abs(y1 - y0) > 10;
                final long dur = Math.max(40, Math.min(1200, System.currentTimeMillis() - downAt));
                bg.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            String cmd = moved
                                    ? ("input swipe " + (int) x0 + " " + (int) y0 + " " + (int) x1 + " "
                                    + (int) y1 + " " + (int) dur)
                                    : ("input tap " + (int) x0 + " " + (int) y0);
                            RootShell.get().run(cmd, 5000);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
            return;
        }
        if (!down) {
            down = true;
            downAt = System.currentTimeMillis();
            startX = xs[0];
            startY = ys[0];
        }
        lastX = xs[0];
        lastY = ys[0];
    }

    public void key(int keyCode, int action) {
        if (ready) {
            Link.W w = new Link.W();
            w.i(keyCode).i(action);
            send(Proto.T_KEY, w.toByteArray());
            return;
        }
        if (fallback && action == 0) {
            bg.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        RootShell.get().run("input keyevent " + keyCode, 5000);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
    }

    public void tapKey(int keyCode) {
        key(keyCode, 0);
        key(keyCode, 1);
    }

    /** 纯 ASCII 走 input text；返回 false 表示需要走剪贴板粘贴。 */
    public boolean text(String s) {
        if (s == null || s.length() == 0) return true;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) return false;
        }
        if (ready) {
            Link.W w = new Link.W();
            w.utf(s);
            send(Proto.T_TEXT, w.toByteArray());
            return true;
        }
        return false;
    }

    public void paste() {
        tapKey(KEYCODE_PASTE);
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (link != null) link.close();
        } catch (Throwable ignored) {
        }
        try {
            if (proc != null) proc.destroy();
        } catch (Throwable ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
        bg.shutdownNow();
        killStaleAgents();
    }

    /**
     * 清理上一次会话残留的根代理进程。
     *
     * <p>不清理的话，旧的 app_process 会继续持有虚拟屏镜像：新会话虽然连上了，
     * 但采集到的是旧镜像，控制端画面就"卡住不动"。这也是长时间反复连接后
     * 出现一堆 app_process 的原因。
     */
    private void killStaleAgents() {
        String cmd = "ps -A -o PID,ARGS 2>/dev/null"
                + " | grep 'vanta[.]remote[.]root[.]RootAgent' | grep -v grep"
                + " | awk '{print $1}' | xargs -r kill -9";
        try {
            Process p = RootShell.get().exec(cmd);
            drainErr(p);
            p.waitFor();
            Thread.sleep(400);
        } catch (Throwable ignored) {
        }
    }
}
