package com.vanta.remote.host;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Surface;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.util.Util;

import java.io.IOException;
import java.net.Socket;

/** 一次远程控制会话：鉴权 + 抓屏下发 + 输入注入。 */
public final class Session implements Injector.Listener {

    /** 音频采样率（AAC-LC 常用值） */
    private static final int AUDIO_RATE = 44100;
    private static final int AUDIO_CHANNELS = 2;

    private final Context ctx;
    private final Socket socket;
    private final PinGate pinGate;
    private final String clientIp;

    private Link link;
    private Injector injector;
    private Capturer capturer;
    private FileReceiver receiver;

    /** 画面是否走根代理的虚拟屏（否则是 screenrecord 兜底） */
    private volatile boolean agentVideo;
    /** 当前编码格式（Proto.CODEC_AVC / CODEC_HEVC） */
    private volatile int videoCodec = Proto.CODEC_AVC;
    /** 控制端是否要音频 */
    private volatile boolean audioOn;
    /** 画面是否走 JPEG 帧（PC 类对端没有硬件解码时） */
    private volatile boolean jpegVideo;
    /** 正在下载的被控端文件 */
    private volatile java.io.FileOutputStream pullOut;
    /** 文件写入串行化（有界队列 + CallerRuns 形成背压），避免拖慢输入处理 */
    private final java.util.concurrent.ThreadPoolExecutor fileExec =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<Runnable>(64),
                    new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());

    private volatile boolean alive = true;
    private volatile long lastRecvAt = System.currentTimeMillis();
    private long ptsUs;
    private long bytesSinceStats;
    private int framesSinceStats;
    private long statsAt = System.currentTimeMillis();

    public Session(Context ctx, Socket socket, PinGate pinGate, String clientIp) {
        this.ctx = ctx.getApplicationContext();
        this.socket = socket;
        this.pinGate = pinGate;
        this.clientIp = clientIp;
    }

    public boolean isAlive() {
        return alive;
    }

    public String clientIp() {
        return clientIp;
    }

    /** 握手：校验版本与 PIN。失败时已把原因回给对方。 */
    public boolean handshake() {
        try {
            link = new Link(socket);
            link.setTimeout(10000);
            Link.Frame f = link.read();
            if (f.type != Proto.T_HELLO) {
                reply(Proto.ST_ERROR, "握手包类型错误");
                return false;
            }
            Link.R r = new Link.R(f.data);
            int ver = r.i();
            String name = r.utf();
            String givenPin = r.utf();
            if (ver != Proto.VERSION) {
                reply(Proto.ST_VERSION, "协议版本 " + ver + " != " + Proto.VERSION);
                return false;
            }
            if (pinGate.expired()) {
                reply(Proto.ST_PIN_EXPIRED, "PIN 已过期，请在被控端重新生成");
                HostCore.log("拒绝来自 " + clientIp + " 的连接：PIN 已过期");
                return false;
            }
            String expectPin = pinGate.currentPin();
            if (!expectPin.isEmpty() && !expectPin.equals(givenPin)) {
                reply(Proto.ST_BAD_PIN, "PIN 校验失败");
                HostCore.log("拒绝来自 " + clientIp + " 的连接：PIN 错误");
                return false;
            }
            Point size = screenSize();
            Link.W w = new Link.W();
            w.i(Proto.ST_OK).utf(Util.deviceName()).i(Util.apiLevel())
                    .i(size.x).i(size.y).i(rotation()).utf("ok");
            link.send(Proto.T_HELLO_RESP, w.toByteArray());
            link.setTimeout(0);
            HostCore.clientConnected = true;
            android.util.Log.i("FYHost", "handshake ok from " + clientIp);
            HostCore.clientInfo = name + " @ " + clientIp;
            HostCore.log("已连接: " + HostCore.clientInfo + (expectPin.isEmpty() ? "（无 PIN）" : ""));
            return true;
        } catch (Throwable t) {
            HostCore.log("握手异常: " + t);
            return false;
        }
    }

    private void reply(int status, String msg) {
        try {
            Link.W w = new Link.W();
            w.i(status).utf("").i(Util.apiLevel()).i(0).i(0).i(0).utf(msg);
            link.send(Proto.T_HELLO_RESP, w.toByteArray());
        } catch (Throwable ignored) {
        }
    }

    private Point screenSize() {
        Point p = new Point(0, 0);
        try {
            Display d = ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
                    .getDisplay(Display.DEFAULT_DISPLAY);
            d.getRealSize(p);
        } catch (Throwable ignored) {
        }
        return p;
    }

    private int rotation() {
        try {
            Display d = ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
                    .getDisplay(Display.DEFAULT_DISPLAY);
            switch (d.getRotation()) {
                case Surface.ROTATION_90:
                    return 90;
                case Surface.ROTATION_180:
                    return 180;
                case Surface.ROTATION_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** 握手成功后启动注入通道、画面与输入线程。 */
    public void start() {
        injector = new Injector(new Injector.Log() {
            @Override
            public void log(String s) {
                HostCore.log(s);
            }
        });
        injector.setListener(this);
        if (!injector.start(ctx)) {
            HostCore.log("注意：根代理未就绪，触摸退化为 input，画面退化为 screenrecord（H.265/音频不可用）");
        }

        receiver = new FileReceiver(ctx, new FileReceiver.Log() {
            @Override
            public void log(String msg) {
                HostCore.log(msg);
                sendLog(msg);
            }
        });

        Point screen = screenSize();
        if (HostCore.jpegOnly) {
            startJpegVideo(screen);
        } else if (injector.isReady() && injector.startVideo(HostCore.codec, screen.x, screen.y, HostCore.bitrate)) {
            agentVideo = true;
            videoCodec = HostCore.codec;
            HostCore.log("画面采集：根代理虚拟屏 " + Proto.codecName(HostCore.codec));
        } else {
            startScreenrecordCapture(screen);
        }

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                inputLoop();
            }
        }, "fy-input");
        t.setDaemon(true);
        t.start();

        Thread s = new Thread(new Runnable() {
            @Override
            public void run() {
                statsLoop();
            }
        }, "fy-stats");
        s.setDaemon(true);
        s.start();
    }

    /** 切到 JPEG 帧模式：给 PC 客户端这类没有硬件解码能力的对端。 */
    private void startJpegVideo(Point screen) {
        if (injector == null || !injector.isReady()) {
            sendLog("根代理不可用，无法提供 JPEG 画面");
            return;
        }
        if (capturer != null) {
            capturer.stop();
            capturer = null;
        }
        injector.stopVideo();
        agentVideo = false;
        jpegVideo = true;
        injector.startJpeg(screen.x, screen.y, HostCore.jpegQuality, HostCore.jpegFps);
        HostCore.log("画面采集：JPEG 帧模式 " + screen.x + "x" + screen.y
                + "，质量 " + HostCore.jpegQuality + "，上限 " + HostCore.jpegFps + "fps");
    }

    /** 切回编码流模式。 */
    private void startCodecVideo() {
        if (injector == null || !injector.isReady()) return;
        injector.stopJpeg();
        jpegVideo = false;
        Point screen = screenSize();
        if (injector.startVideo(HostCore.codec, screen.x, screen.y, HostCore.bitrate)) {
            agentVideo = true;
            videoCodec = HostCore.codec;
            HostCore.log("画面采集：切回 " + Proto.codecName(HostCore.codec));
        } else {
            startScreenrecordCapture(screen);
        }
    }

    /** 兜底采集：root shell 里跑 screenrecord（只有 H.264，单次 180 秒）。 */
    private void startScreenrecordCapture(Point screen) {
        agentVideo = false;
        videoCodec = Proto.CODEC_AVC;
        capturer = new Capturer(new Capturer.Exec() {
            @Override
            public Process run(String shellCmd) throws IOException {
                return RootShell.get().exec(shellCmd);
            }
        }, HostCore.bitrate, new Capturer.Sink() {
            @Override
            public void onConfig(byte[] sps, byte[] pps, int width, int height) {
                sendConfig(Proto.CODEC_AVC, sps, pps, width, height);
            }

            @Override
            public void onAccessUnit(byte[] avcc, boolean keyframe) {
                sendVideo(avcc, keyframe);
            }

            @Override
            public void onLog(String msg) {
                HostCore.log(msg);
                sendLog(msg);
            }
        });
        capturer.setDisplaySize(screen.x, screen.y);
        capturer.start();
    }

    private void sendLog(String msg) {
        Link l = link;
        if (l == null || !alive) return;
        try {
            Link.W payload = new Link.W();
            payload.utf(msg);
            l.send(Proto.T_LOG, payload.toByteArray());
        } catch (Throwable ignored) {
        }
    }

    private void sendConfig(int codec, byte[] csd0, byte[] csd1, int w, int h) {
        Link l = link;
        if (l == null || !alive) return;
        try {
            Link.W payload = new Link.W();
            payload.i(codec).i(w).i(h).i(rotation()).bytes(csd0).bytes(csd1);
            l.send(Proto.T_VIDEO_CONFIG, payload.toByteArray());
            HostCore.log("视频流已就绪: " + Proto.codecName(codec) + " " + w + "x" + h
                    + " 旋转" + rotation() + "°");
        } catch (Throwable e) {
            close("发送视频配置失败: " + e.getMessage());
        }
    }

    private void sendVideo(byte[] avcc, boolean keyframe) {
        Link l = link;
        if (l == null || !alive) return;
        try {
            Link.W payload = new Link.W();
            payload.l(ptsUs).i(keyframe ? 1 : 0).bytes(avcc);
            ptsUs += 16666L;
            l.send(Proto.T_VIDEO_DATA, payload.toByteArray());
            bytesSinceStats += avcc.length + 24;
            framesSinceStats++;
        } catch (Throwable e) {
            close("发送视频数据失败: " + e.getMessage());
        }
    }

    private void statsLoop() {
        try {
        while (alive) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
            long now = System.currentTimeMillis();
            long dt = Math.max(1, now - statsAt);
            int fps = (int) (framesSinceStats * 1000L / dt);
            int kbps = (int) (bytesSinceStats * 8L / dt);
            framesSinceStats = 0;
            bytesSinceStats = 0;
            statsAt = now;
            HostCore.statFps = fps;
            HostCore.statKbps = kbps;
            Link l = link;
            if (l == null) break;
            try {
                Link.W payload = new Link.W();
                payload.i(fps).i(kbps);
                l.send(Proto.T_STATS, payload.toByteArray());
            } catch (Throwable e) {
                close("连接已断开");
                return;
            }
            if (now - lastRecvAt > 30000) {
                close("控制端 30 秒无响应");
                return;
            }
            HostCore.notifyChanged();
        }
        } catch (Throwable t) {
            HostCore.log("统计线程结束: " + t);
        }
    }

    private void inputLoop() {
        try {
            while (alive) {
                Link.Frame f = link.read();
                lastRecvAt = System.currentTimeMillis();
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
                        if (injector != null) injector.touch(ids, xs, ys);
                        break;
                    }
                    case Proto.T_KEY: {
                        Link.R r = new Link.R(f.data);
                        if (injector != null) injector.key(r.i(), r.i());
                        break;
                    }
                    case Proto.T_TEXT: {
                        String text = new Link.R(f.data).utf();
                        boolean done = injector != null && injector.isReady() && injector.text(text);
                        if (!done) pasteViaClipboard(text);
                        break;
                    }
                    case Proto.T_CLIP_SET: {
                        // 只写剪贴板，不粘贴
                        String text = new Link.R(f.data).utf();
                        try {
                            ClipboardManager cm =
                                    (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(ClipData.newPlainText("vanta", text));
                            sendLog("已写入被控端剪贴板 (" + text.length() + " 字)");
                        } catch (Throwable e) {
                            sendLog("写入剪贴板失败: " + e);
                        }
                        break;
                    }
                    case Proto.T_QUALITY: {
                        Link.R qr = new Link.R(f.data);
                        int br = qr.i();
                        int div = qr.i();
                        if (agentVideo) {
                            if (injector != null) injector.setQuality(br, div);
                        } else if (capturer != null) {
                            capturer.setParams(br, div);
                        }
                        break;
                    }
                    case Proto.T_VIDEO_FMT: {
                        int mode = new Link.R(f.data).i();
                        if (mode >= 1 && !jpegVideo) {
                            startJpegVideo(screenSize());
                            sendLog("对端请求 JPEG 画面，已切换");
                        } else if (mode == 0 && jpegVideo) {
                            startCodecVideo();
                            sendLog("对端请求编码流，已切回");
                        }
                        break;
                    }
                    case Proto.T_AUDIO_ON: {
                        audioOn = new Link.R(f.data).i() != 0;
                        if (!audioOn) {
                            if (injector != null) injector.stopAudio();
                            break;
                        }
                        if (!HostCore.audioEnabled) {
                            sendLog("被控端关闭了音频转发（可在被控端界面打开）");
                            audioOn = false;
                            break;
                        }
                        if (injector != null && !injector.startAudio(AUDIO_RATE, AUDIO_CHANNELS)) {
                            sendLog("根代理不可用，无法转发音频");
                            audioOn = false;
                        }
                        break;
                    }
                    case Proto.T_CODEC_REQ: {
                        int c = new Link.R(f.data).i();
                        HostCore.codec = c;
                        if (agentVideo && injector != null) {
                            Point sc = screenSize();
                            injector.stopVideo();
                            injector.startVideo(c, sc.x, sc.y, HostCore.bitrate);
                            videoCodec = c;
                            sendLog("已切换编码为 " + Proto.codecName(c));
                        } else {
                            sendLog("当前是 screenrecord 兜底采集，只支持 H.264");
                        }
                        break;
                    }
                    case Proto.T_FILE_LIST_REQ: {
                        String path = new Link.R(f.data).utf();
                        if (injector == null || !injector.listFiles(path)) {
                            sendLog("根代理不可用，无法浏览被控端文件");
                            Link l = link;
                            if (l != null) {
                                Link.W w2 = new Link.W();
                                w2.utf(path).i(0);
                                l.send(Proto.T_FILE_LIST_RESP, w2.toByteArray());
                            }
                        }
                        break;
                    }
                    case Proto.T_FILE_PULL_REQ: {
                        String path = new Link.R(f.data).utf();
                        if (injector == null || !injector.pullFile(path)) {
                            Link l = link;
                            if (l != null) {
                                Link.W w2 = new Link.W();
                                w2.utf("根代理不可用，无法拉取被控端文件");
                                l.send(Proto.T_FILE_PULL_ERR, w2.toByteArray());
                            }
                        }
                        break;
                    }
                    case Proto.T_FILE_BEGIN: {
                        Link.R fr = new Link.R(f.data);
                        final String fileName = fr.utf();
                        final long total = fr.l();
                        final FileReceiver rx = receiver;
                        if (rx != null) {
                            fileExec.execute(new Runnable() {
                                @Override
                                public void run() {
                                    rx.begin(fileName, total);
                                }
                            });
                        }
                        break;
                    }
                    case Proto.T_FILE_CHUNK: {
                        byte[] chunk = new Link.R(f.data).bytes();
                        final FileReceiver rx2 = receiver;
                        if (rx2 != null && chunk.length > 0) {
                            final byte[] copy = chunk;
                            fileExec.execute(new Runnable() {
                                @Override
                                public void run() {
                                    rx2.chunk(copy);
                                }
                            });
                        }
                        break;
                    }
                    case Proto.T_FILE_END: {
                        final FileReceiver rx3 = receiver;
                        if (rx3 != null) {
                            fileExec.execute(new Runnable() {
                                @Override
                                public void run() {
                                    rx3.end();
                                }
                            });
                        }
                        break;
                    }
                    case Proto.T_CLIP_GET: {
                        sendClipboard();
                        break;
                    }
                    case Proto.T_REQ_KEY: {
                        if (agentVideo) {
                            if (injector != null) injector.requestKeyframe();
                        } else if (capturer != null) {
                            capturer.requestKeyframe();
                        }
                        break;
                    }
                    case Proto.T_PRIVACY: {
                        boolean on = f.data.length > 0 && f.data[0] != 0;
                        PrivacyCurtain.set(ctx, on);
                        boolean black = PrivacyCurtain.isApplied();
                        sendLog(black ? "隐私黑屏已开启（本机屏幕亮度已调至 0）"
                                : (on ? "隐私黑屏开启失败（root 不可用？）"
                                : "隐私黑屏已关闭，屏幕亮度已恢复"));
                        break;
                    }
                    case Proto.T_PING: {
                        link.send(Proto.T_PONG, new byte[0]);
                        break;
                    }
                    case Proto.T_BYE: {
                        HostCore.log("控制端主动断开");
                        alive = false;
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (Throwable t) {
            if (alive) HostCore.log("输入通道结束: " + t.getMessage());
        } finally {
            close("会话结束");
        }
    }

    private void pasteViaClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("vanta", text));
            if (injector != null) injector.paste();
        } catch (Throwable t) {
            HostCore.log("粘贴失败: " + t);
        }
    }

    private void sendClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            String text = "";
            if (cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(ctx);
                if (cs != null) text = cs.toString();
            }
            Link l = link;
            if (l == null) return;
            Link.W payload = new Link.W();
            payload.utf(text);
            l.send(Proto.T_CLIP_DATA, payload.toByteArray());
        } catch (Throwable t) {
            HostCore.log("读取剪贴板失败: " + t);
        }
    }

    /* ================= 根代理回传（视频 / 音频 / 文件） ================= */

    @Override
    public void onAgentVideoConfig(int codec, byte[] csd0, byte[] csd1, int width, int height) {
        videoCodec = codec;
        sendConfig(codec, csd0, csd1, width, height);
    }

    @Override
    public void onAgentVideoFrame(byte[] annexb, long ptsUs, boolean keyframe) {
        sendVideo(annexb, keyframe);
    }

    @Override
    public void onAgentJpegFrame(byte[] jpeg, int width, int height, long ptsUs) {
        Link l = link;
        if (l == null || !alive || jpeg == null || jpeg.length == 0) return;
        try {
            Link.W w = new Link.W();
            w.i(width).i(height).l(ptsUs).bytes(jpeg);
            l.send(Proto.T_JPEG_FRAME, w.toByteArray());
            framesSinceStats++;
            bytesSinceStats += jpeg.length + 24;
        } catch (Throwable e) {
            close("发送 JPEG 帧失败: " + e.getMessage());
        }
    }

    @Override
    public void onAgentAudioConfig(int sampleRate, int channels, byte[] asc) {
        Link l = link;
        if (l == null || !alive) return;
        try {
            Link.W w = new Link.W();
            w.i(sampleRate).i(channels).bytes(asc);
            l.send(Proto.T_AUDIO_CONFIG, w.toByteArray());
            HostCore.log("音频流已就绪: " + sampleRate + "Hz " + channels + "ch");
        } catch (Throwable e) {
            close("发送音频配置失败: " + e.getMessage());
        }
    }

    @Override
    public void onAgentAudioFrame(byte[] frame, long ptsUs) {
        Link l = link;
        if (l == null || !alive || !audioOn) return;
        try {
            Link.W w = new Link.W();
            w.l(ptsUs).bytes(frame);
            l.send(Proto.T_AUDIO_DATA, w.toByteArray());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAgentFileList(String path, java.util.List<Injector.Entry> entries) {
        Link l = link;
        if (l == null || !alive) return;
        try {
            Link.W w = new Link.W();
            w.utf(path).i(entries.size());
            for (Injector.Entry e : entries) {
                w.utf(e.name).l(e.size).i(e.dir ? 1 : 0);
            }
            l.send(Proto.T_FILE_LIST_RESP, w.toByteArray());
        } catch (Throwable e) {
            HostCore.log("发送目录列表失败: " + e);
        }
    }

    @Override
    public void onAgentPullBegin(String name, long size) {
        Link l = link;
        if (l == null) return;
        try {
            Link.W w = new Link.W();
            w.utf(name).l(size);
            l.send(Proto.T_FILE_PULL_BEGIN, w.toByteArray());
            HostCore.log("控制端正在拉取: " + name + " (" + (size / 1024) + " KB)");
        } catch (Throwable e) {
            HostCore.log("开始拉取失败: " + e);
        }
    }

    @Override
    public void onAgentPullChunk(byte[] data) {
        Link l = link;
        if (l == null || data == null || data.length == 0) return;
        try {
            Link.W w = new Link.W();
            w.raw(data);
            l.send(Proto.T_FILE_PULL_CHUNK, w.toByteArray());
        } catch (Throwable e) {
            HostCore.log("转发文件块失败: " + e);
        }
    }

    @Override
    public void onAgentPullEnd() {
        Link l = link;
        if (l == null) return;
        try {
            l.send(Proto.T_FILE_PULL_END, new byte[0]);
            HostCore.log("文件拉取完成");
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAgentPullError(String msg) {
        Link l = link;
        if (l == null) return;
        try {
            Link.W w = new Link.W();
            w.utf(msg);
            l.send(Proto.T_FILE_PULL_ERR, w.toByteArray());
        } catch (Throwable ignored) {
        }
        HostCore.log("拉取失败: " + msg);
    }

    @Override
    public void onAgentLog(String msg) {
        HostCore.log(msg);
    }

    public void close(String reason) {
        if (!alive) {
            cleanup();
            return;
        }
        alive = false;
        if (reason != null) HostCore.log(reason);
        cleanup();
    }

    private void cleanup() {
        HostCore.clientConnected = false;
        HostCore.clientInfo = "";
        HostCore.statFps = 0;
        HostCore.statKbps = 0;
        // 控制端断开后必须恢复亮度，避免手机一直黑屏
        PrivacyCurtain.restore(ctx);
        if (capturer != null) {
            capturer.stop();
            capturer = null;
        }
        if (jpegVideo && injector != null) {
            injector.stopJpeg();
            jpegVideo = false;
        }
        try {
            fileExec.shutdown();
            if (!fileExec.awaitTermination(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                fileExec.shutdownNow();
            }
        } catch (Throwable ignored) {
        }
        if (receiver != null) {
            receiver.end();
            receiver = null;
        }
        if (injector != null) {
            injector.close();
            injector = null;
        }
        if (link != null) {
            link.close();
            link = null;
        }
        try {
            socket.close();
        } catch (Throwable ignored) {
        }
        HostCore.notifyChanged();
    }
}
