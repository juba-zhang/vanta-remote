package com.vanta.remote.root;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.List;

/**
 * VANTA 根代理：以 root 身份跑在 app_process 里，替 App 干所有需要系统权限的活。
 *
 * 职责：
 *  1. 输入注入（精确到帧的多点触摸 / 按键 / ASCII 文本）；
 *  2. 屏幕采集（SurfaceControl 虚拟屏 + MediaCodec，H.264 或 H.265）；
 *  3. 音频采集（AudioRecord REMOTE_SUBMIX + AAC-LC）；
 *  4. 文件浏览与读取（读 /sdcard，供控制端反向拉文件）。
 *
 * 启动方式（由 App 侧 Injector 用 su 拉起）：
 *   CLASSPATH=&lt;apk&gt; app_process /system/bin com.vanta.remote.root.RootAgent &lt;port&gt;
 * 随后本进程主动回连 127.0.0.1:&lt;port&gt;，双方用同一套 [type][len][payload] 帧通信。
 *
 * 为什么要单独一个进程：注入需要 INJECT_EVENTS、虚拟屏需要 SurfaceControl 隐藏接口、
 * 音频需要 CAPTURE_AUDIO_OUTPUT、文件需要读别人目录 —— 这些 App 自身都拿不到，root uid 才有。
 */
public final class RootAgent {

    /** InputInject 构造会抛受检异常，放到 run() 里再建 */
    private InputInject inject;
    private final Object stateLock = new Object();

    private Link link;
    private ScreenEncoder screen;
    private AudioEncoder audio;
    private JpegCapturer jpeg;
    private volatile boolean running = true;

    public static void main(String[] args) {
        int port = 0;
        try {
            port = Integer.parseInt(args[0]);
        } catch (Throwable ignored) {
        }
        if (port <= 0) {
            System.err.println("usage: RootAgent <port>");
            return;
        }
        // 主线程要有 Looper：DisplayManager / 虚拟屏内部会往主线程投递消息
        ActivityThreadHolder.prepareMainThread();
        ActivityThreadHolder.warmUp();
        final int p = port;
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    new RootAgent().run(p);
                } catch (Throwable t) {
                    t.printStackTrace();
                } finally {
                    try {
                        android.os.Looper.getMainLooper().quit();
                    } catch (Throwable ignored) {
                    }
                    // 兜底：即使 stopMedia() 卡在 MediaCodec 释放里，也必须让进程真的退出，
                    // 否则残留的根代理会一直占着虚拟屏，下一次会话画面就卡住不动。
                    Thread kill = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Thread.sleep(1500);
                            } catch (Throwable ignored) {
                            }
                            Runtime.getRuntime().halt(0);
                        }
                    }, "vanta-agent-exit");
                    kill.setDaemon(true);
                    kill.start();
                }
            }
        }, "vanta-agent");
        worker.setDaemon(true);
        worker.start();
        try {
            android.os.Looper.loop();
        } catch (Throwable ignored) {
        }
    }

    private void run(int port) throws Exception {
        inject = new InputInject();
        Socket s = new Socket(InetAddress.getByName("127.0.0.1"), port);
        s.setTcpNoDelay(true);
        Link l = new Link(s);
        link = l;
        l.send(Proto.T_PONG, new byte[0]); // 就绪握手
        try {
            loop(l);
        } finally {
            running = false;
            stopMedia();
            try {
                l.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void loop(Link l) throws IOException {
        while (running) {
            Link.Frame f = l.read();
            switch (f.type) {
                case Proto.T_TOUCH: {
                    Link.R r = new Link.R(f.data);
                    int n = r.i();
                    if (n < 0 || n > 10) break;
                    int[] ids = new int[n];
                    float[] xs = new float[n];
                    float[] ys = new float[n];
                    for (int i = 0; i < n; i++) {
                        ids[i] = r.i();
                        xs[i] = r.f();
                        ys[i] = r.f();
                    }
                    inject.touch(ids, xs, ys);
                    break;
                }
                case Proto.T_KEY: {
                    Link.R r = new Link.R(f.data);
                    inject.key(r.i(), r.i());
                    break;
                }
                case Proto.T_TEXT: {
                    Link.R r = new Link.R(f.data);
                    String text = r.utf();
                    if (!inject.text(text)) System.err.println("text not ascii: " + text);
                    break;
                }
                case Proto.T_VIDEO_START: {
                    Link.R r = new Link.R(f.data);
                    final int codec = r.i();
                    int w = r.i();
                    int h = r.i();
                    final int bitrate = r.i();
                    startScreen(codec, w, h, bitrate);
                    break;
                }
                case Proto.T_VIDEO_STOP:
                    stopScreen();
                    break;
                case Proto.T_QUALITY: {
                    Link.R r = new Link.R(f.data);
                    int br = r.i();
                    int div = r.i();
                    ScreenEncoder se = screen;
                    if (se != null) se.setParams(br, div);
                    break;
                }
                case Proto.T_REQ_KEY: {
                    ScreenEncoder se = screen;
                    if (se != null) se.requestKeyFrame();
                    break;
                }
                case Proto.T_AUDIO_START: {
                    Link.R r = new Link.R(f.data);
                    int sr = r.i();
                    int ch = r.i();
                    startAudio(sr, ch);
                    break;
                }
                case Proto.T_AUDIO_STOP:
                    stopAudio();
                    break;
                case Proto.T_JPEG_START: {
                    Link.R r = new Link.R(f.data);
                    int w = r.i();
                    int h = r.i();
                    int q = r.i();
                    int fps = r.i();
                    startJpeg(w, h, q, fps);
                    break;
                }
                case Proto.T_JPEG_STOP:
                    stopJpeg();
                    break;
                case Proto.T_FILE_LIST_REQ: {
                    final String path = new Link.R(f.data).utf();
                    replyList(path);
                    break;
                }
                case Proto.T_FILE_PULL_REQ: {
                    final String path = new Link.R(f.data).utf();
                    pullFile(path);
                    break;
                }
                case Proto.T_PING:
                    l.send(Proto.T_PONG, new byte[0]);
                    break;
                case Proto.T_BYE:
                    running = false;
                    if (inject != null) inject.releaseAll();
                    break;
                default:
                    break;
            }
        }
    }

    /* ---------------- 屏幕采集 ---------------- */

    private void startScreen(int codec, int w, int h, int bitrate) {
        synchronized (stateLock) {
            if (screen != null && screen.isRunning()) {
                screen.setParams(bitrate, 1);
                return;
            }
            ScreenEncoder se = new ScreenEncoder(new ScreenEncoder.Sink() {
                @Override
                public void onConfig(int codec, byte[] csd0, byte[] csd1, int w, int h) {
                    sendVideoConfig(codec, csd0, csd1, w, h);
                }

                @Override
                public void onFrame(byte[] annexb, long ptsUs, boolean keyframe) {
                    sendVideoFrame(annexb, ptsUs, keyframe);
                }

                @Override
                public void onLog(String msg) {
                    log(msg);
                }
            });
            se.setDisplaySize(w, h);
            se.start(codec, bitrate, 1);
            screen = se;
        }
    }

    private void stopScreen() {
        synchronized (stateLock) {
            if (screen != null) {
                screen.stop();
                screen = null;
            }
        }
    }

    /* ---------------- 音频采集 ---------------- */

    private void startAudio(int sampleRate, int channels) {
        synchronized (stateLock) {
            if (audio != null && audio.isRunning()) return;
            AudioEncoder ae = new AudioEncoder(new AudioEncoder.Sink() {
                @Override
                public void onConfig(int sr, int ch, byte[] asc) {
                    sendAudioConfig(sr, ch, asc);
                }

                @Override
                public void onFrame(byte[] frame, long ptsUs) {
                    sendAudioFrame(frame, ptsUs);
                }

                @Override
                public void onLog(String msg) {
                    log(msg);
                }
            });
            ae.start(sampleRate, channels);
            audio = ae;
        }
    }

    private void stopAudio() {
        synchronized (stateLock) {
            if (audio != null) {
                audio.stop();
                audio = null;
            }
        }
    }

    private void stopMedia() {
        stopScreen();
        stopAudio();
        stopJpeg();
    }

    /* ---------------- JPEG 抓屏（给 PC 类对端） ---------------- */

    private void startJpeg(int w, int h, int quality, int fps) {
        synchronized (stateLock) {
            if (jpeg != null && jpeg.isRunning()) return;
            JpegCapturer jc = new JpegCapturer(new JpegCapturer.Sink() {
                @Override
                public void onFrame(byte[] data, int width, int height, long ptsUs) {
                    try {
                        Link.W p = new Link.W();
                        p.i(width).i(height).l(ptsUs).bytes(data);
                        link.send(Proto.T_JPEG_FRAME, p.toByteArray());
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onLog(String msg) {
                    log(msg);
                }
            });
            jc.setQuality(quality);
            jc.setMaxFps(fps);
            if (jc.start(w, h)) jpeg = jc;
        }
    }

    private void stopJpeg() {
        synchronized (stateLock) {
            if (jpeg != null) {
                jpeg.stop();
                jpeg = null;
            }
        }
    }

    /* ---------------- 文件 ---------------- */

    private void replyList(String path) {
        try {
            List<FileOps.Entry> list = FileOps.list(path);
            Link.W w = new Link.W();
            w.utf(path == null ? "" : path).i(list.size());
            for (FileOps.Entry e : list) {
                w.utf(e.name).l(e.size).i(e.dir ? 1 : 0);
            }
            link.send(Proto.T_FILE_LIST_RESP, w.toByteArray());
        } catch (Throwable t) {
            log("列目录失败: " + t);
        }
    }

    private void pullFile(final String path) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                FileOps.read(path, new FileOps.ChunkSink() {
                    @Override
                    public void onBegin(String name, long size) throws Exception {
                        Link.W w = new Link.W();
                        w.utf(name).l(size);
                        link.send(Proto.T_FILE_PULL_BEGIN, w.toByteArray());
                    }

                    @Override
                    public void onChunk(byte[] data, int len) throws Exception {
                        Link.W w = new Link.W();
                        w.raw(data, 0, len);
                        link.send(Proto.T_FILE_PULL_CHUNK, w.toByteArray());
                    }

                    @Override
                    public void onEnd() throws Exception {
                        link.send(Proto.T_FILE_PULL_END, new byte[0]);
                    }

                    @Override
                    public void onError(String msg) {
                        try {
                            Link.W w = new Link.W();
                            w.utf(msg);
                            link.send(Proto.T_FILE_PULL_ERR, w.toByteArray());
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        }, "vanta-pull");
        t.setDaemon(true);
        t.start();
    }

    /* ---------------- 发送 ---------------- */

    private void sendVideoConfig(int codec, byte[] csd0, byte[] csd1, int w, int h) {
        try {
            Link.W w2 = new Link.W();
            w2.i(codec).i(w).i(h).i(rotation()).bytes(csd0).bytes(csd1);
            link.send(Proto.T_VIDEO_CONFIG, w2.toByteArray());
        } catch (Throwable t) {
            log("发送视频配置失败: " + t);
        }
    }

    private void sendVideoFrame(byte[] annexb, long ptsUs, boolean keyframe) {
        try {
            Link.W w = new Link.W();
            w.l(ptsUs).i(keyframe ? 1 : 0).bytes(annexb);
            link.send(Proto.T_VIDEO_DATA, w.toByteArray());
        } catch (Throwable t) {
            log("发送视频帧失败: " + t);
        }
    }

    private void sendAudioConfig(int sampleRate, int channels, byte[] asc) {
        try {
            Link.W w = new Link.W();
            w.i(sampleRate).i(channels).bytes(asc);
            link.send(Proto.T_AUDIO_CONFIG, w.toByteArray());
        } catch (Throwable t) {
            log("发送音频配置失败: " + t);
        }
    }

    private void sendAudioFrame(byte[] frame, long ptsUs) {
        try {
            Link.W w = new Link.W();
            w.l(ptsUs).bytes(frame);
            link.send(Proto.T_AUDIO_DATA, w.toByteArray());
        } catch (Throwable t) {
            log("发送音频帧失败: " + t);
        }
    }

    private void log(String msg) {
        android.util.Log.i("VantaAgent", msg);
        try {
            Link.W w = new Link.W();
            w.utf(msg);
            link.send(Proto.T_LOG, w.toByteArray());
        } catch (Throwable ignored) {
        }
    }

    /** 当前屏幕旋转角（送给控制端做画面方向提示）。 */
    private int rotation() {
        try {
            android.content.Context ctx = ActivityThreadHolder.context();
            if (ctx == null) return 0;
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(
                            android.content.Context.DISPLAY_SERVICE);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            switch (d.getRotation()) {
                case android.view.Surface.ROTATION_90:
                    return 90;
                case android.view.Surface.ROTATION_180:
                    return 180;
                case android.view.Surface.ROTATION_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Throwable t) {
            return 0;
        }
    }
}
