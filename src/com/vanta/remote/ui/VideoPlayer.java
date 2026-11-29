package com.vanta.remote.ui;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * H.264 解码播放器。
 *
 * 收到的是 Annex-B（起始码分隔）访问单元，配上 csd-0/csd-1（SPS/PPS）喂给 MediaCodec，
 * 解码后直接渲染到 SurfaceView 的 Surface，由系统合成器缩放到视图尺寸。
 *
 * 线程模型：所有 MediaCodec 调用都只发生在解码线程上（configure / 喂帧 / 释放），
 * 主线程只做「登记 Surface」和「入队配置」，避免 configure 与 release 竞争导致
 * native_configure 抛 IllegalArgumentException。
 */
public final class VideoPlayer {

    public interface Listener {
        void onVideoSize(int w, int h, int rotation);

        void onStatus(String msg);
    }

    private static final int MSG_CONFIG = 1;
    private static final int MSG_FRAME = 2;

    private static final class Item {
        int kind;
        int codec;
        byte[] sps;
        byte[] pps;
        byte[] data;
        int w;
        int h;
        int rotation;
        long pts;
    }

    private final LinkedBlockingQueue<Item> queue = new LinkedBlockingQueue<Item>(48);
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
    private final Listener listener;

    private volatile Surface surface;
    private volatile boolean running;
    private Thread thread;

    /** 只在解码线程访问 */
    private MediaCodec codec;
    private boolean configured;
    private int lastW = -1;
    private int lastH = -1;
    private int lastCodec = -1;
    private long rendered;
    private long fed;
    private long droppedFrames;

    /** 线程间共享：最近一次配置，供 attachSurface 触发重建 */
    private volatile Item pendingConfig;

    /** 解码线程专用：当前解码器绑定的 Surface */
    private Surface configuredSurface;

    public VideoPlayer(Listener listener) {
        this.listener = listener;
    }

    /** Surface 就绪/变化时调用（主线程）。 */
    public void attachSurface(Surface s) {
        surface = s;
        Item cfg = pendingConfig;
        if (cfg != null) queue.offer(cfg);
    }

    public void detachSurface() {
        surface = null;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "fy-decode");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(800);
            } catch (InterruptedException ignored) {
            }
        }
    }

    /** 新配置（编码格式/分辨率/旋转/csd 变化）。 */
    public void config(int codec, byte[] sps, byte[] pps, int w, int h, int rotation) {
        Item it = new Item();
        it.kind = MSG_CONFIG;
        it.codec = codec;
        it.sps = sps;
        it.pps = pps;
        it.w = w;
        it.h = h;
        it.rotation = rotation;
        queue.clear();
        queue.offer(it);
    }

    public void frame(byte[] avcc, long pts) {
        Item it = new Item();
        it.kind = MSG_FRAME;
        it.data = avcc;
        it.pts = pts;
        if (!queue.offer(it)) droppedFrames++;
    }

    public long dropped() {
        return droppedFrames;
    }

    public long rendered() {
        return rendered;
    }

    private void loop() {
        while (running) {
            Item it;
            try {
                it = queue.poll(20, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                break;
            }
            try {
                if (it != null) {
                    if (it.kind == MSG_CONFIG) {
                        pendingConfig = it;
                        configure(it);
                    } else {
                        feed(it);
                    }
                }
                drain();
            } catch (Throwable t) {
                Log.e("FYVid", "loop error", t);
                listener.onStatus("解码异常: " + t);
                releaseCodec();
            }
        }
        releaseCodec();
    }

    private void configure(Item cfg) {
        Surface s = surface;
        if (s == null || !s.isValid()) return;
        boolean sizeChanged = cfg.w != lastW || cfg.h != lastH || cfg.codec != lastCodec;
        boolean surfaceChanged = !s.equals(configuredSurface);
        if (configured && codec != null && !sizeChanged && !surfaceChanged) return;

        releaseCodec();

        // 先按「低延迟 + direct CSD」配置，个别解码器不认就降级重试
        if (tryConfigure(cfg, true)) return;
        if (tryConfigure(cfg, false)) return;

        listener.onStatus("解码器不可用（该设备可能缺少 " + (cfg.codec == 1 ? "HEVC" : "AVC") + " 解码器）");
    }

    private boolean tryConfigure(Item cfg, boolean lowLatency) {
        MediaCodec c = null;
        try {
            String mime = cfg.codec == 1 ? "video/hevc" : "video/avc";
            MediaFormat format = MediaFormat.createVideoFormat(mime,
                    cfg.w > 0 ? cfg.w : 720, cfg.h > 0 ? cfg.h : 1280);
            format.setByteBuffer("csd-0", csdBuffer(cfg.sps));
            if (cfg.codec != 1 && cfg.pps != null && cfg.pps.length > 0) {
                format.setByteBuffer("csd-1", csdBuffer(cfg.pps));
            }
            if (lowLatency) {
                try {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                } catch (Throwable ignored) {
                }
            }
            c = MediaCodec.createDecoderByType(mime);
            c.configure(format, surface, null, 0);
            c.start();
            codec = c;
            configured = true;
            configuredSurface = surface;
            lastW = cfg.w;
            lastH = cfg.h;
            lastCodec = cfg.codec;
            Log.i("FYVid", "decoder ready " + mime + " " + cfg.w + "x" + cfg.h + " lowLatency=" + lowLatency);
            listener.onVideoSize(cfg.w, cfg.h, cfg.rotation);
            listener.onStatus("解码器就绪 " + cfg.w + "x" + cfg.h);
            return true;
        } catch (Throwable t) {
            Log.w("FYVid", "configure failed lowLatency=" + lowLatency + " : " + t);
            configured = false;
            if (c != null) {
                try {
                    c.release();
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
    }

    /** 裸 NAL -> 带 00 00 00 01 起始码的 direct buffer。 */
    private static ByteBuffer csdBuffer(byte[] nal) {
        if (nal == null) nal = new byte[0];
        boolean hasStartCode = nal.length >= 3 && nal[0] == 0 && nal[1] == 0 && nal[2] == 1;
        int prefix = hasStartCode ? 0 : 4;
        ByteBuffer buf = ByteBuffer.allocateDirect(nal.length + prefix);
        if (prefix == 4) {
            buf.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 1);
        }
        buf.put(nal);
        buf.flip();
        return buf;
    }

    private void feed(Item it) {
        MediaCodec c = codec;
        if (c == null || !configured) return;
        int idx;
        try {
            idx = c.dequeueInputBuffer(5000);
        } catch (Throwable t) {
            releaseCodec();
            return;
        }
        if (idx < 0) {
            droppedFrames++;

            return;
        }
        try {
            ByteBuffer buf = c.getInputBuffer(idx);
            if (buf == null) return;
            buf.clear();
            if (it.data.length > buf.capacity()) {
                // 极少见：AU 比输入缓冲区大，丢弃这一帧让解码器继续工作
                c.queueInputBuffer(idx, 0, 0, it.pts, 0);
                droppedFrames++;
                return;
            }
            buf.put(it.data);
            c.queueInputBuffer(idx, 0, it.data.length, it.pts, 0);
            fed++;
        } catch (Throwable t) {
            Log.w("FYVid", "feed failed: " + t);
            releaseCodec();
        }
    }

    private void drain() {
        MediaCodec c = codec;
        if (c == null || !configured) return;
        while (true) {
            int out;
            try {
                out = c.dequeueOutputBuffer(bufferInfo, 0);
            } catch (Throwable t) {
                releaseCodec();
                return;
            }
            if (out >= 0) {
                try {
                    c.releaseOutputBuffer(out, true);
                    rendered++;
                    if (rendered % 300 == 0) Log.i("FYVid", "rendered=" + rendered);
                } catch (Throwable ignored) {
                }
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i("FYVid", "output format " + c.getOutputFormat());
            } else {
                return;
            }
        }
    }

    private void releaseCodec() {
        configured = false;
        configuredSurface = null;
        lastW = -1;
        lastH = -1;
        lastCodec = -1;
        MediaCodec c = codec;
        codec = null;
        if (c != null) {
            try {
                c.stop();
            } catch (Throwable ignored) {
            }
            try {
                c.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
