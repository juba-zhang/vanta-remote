package com.vanta.remote.ui;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 控制端音频播放：AAC-LC 硬件解码 -> AudioTrack 直出。
 *
 * 被控端把系统声音（REMOTE_SUBMIX）编成裸 AAC 帧发过来，这里解码成 PCM 交给 AudioTrack。
 * 和 VideoPlayer 一样，所有 MediaCodec 调用都锁在解码线程上，主线程只入队。
 */
public final class AudioPlayer {

    public interface Listener {
        void onStatus(String msg);
    }

    private static final int MSG_CONFIG = 1;
    private static final int MSG_FRAME = 2;

    private static final class Item {
        int kind;
        int sampleRate;
        int channels;
        byte[] asc;
        byte[] data;
        long pts;
    }

    private final LinkedBlockingQueue<Item> queue = new LinkedBlockingQueue<Item>(256);
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final Listener listener;

    private volatile boolean running;
    private Thread thread;

    private MediaCodec codec;
    private AudioTrack track;
    private boolean configured;
    private int sampleRate = 44100;
    private int channels = 2;
    private long fed;
    private long rendered;
    private int dropped;

    public AudioPlayer(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "fy-audio-dec");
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
                t.join(600);
            } catch (InterruptedException ignored) {
            }
        }
        releaseAll();
    }

    public void config(int sampleRate, int channels, byte[] asc) {
        Item it = new Item();
        it.kind = MSG_CONFIG;
        it.sampleRate = sampleRate;
        it.channels = channels;
        it.asc = asc;
        queue.clear();
        queue.offer(it);
    }

    public void frame(byte[] aac, long pts) {
        Item it = new Item();
        it.kind = MSG_FRAME;
        it.data = aac;
        it.pts = pts;
        if (!queue.offer(it)) dropped++;
    }

    public long rendered() {
        return rendered;
    }

    private void loop() {
        while (running) {
            Item it;
            try {
                it = queue.poll(30, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                break;
            }
            try {
                if (it != null) {
                    if (it.kind == MSG_CONFIG) configure(it);
                    else feed(it);
                }
                drain();
            } catch (Throwable t) {
                Log.w("FYAudio", "loop: " + t);
                listener.onStatus("音频异常: " + t);
                releaseAll();
            }
        }
        releaseAll();
    }

    private void configure(Item cfg) {
        releaseAll();
        try {
            sampleRate = cfg.sampleRate > 0 ? cfg.sampleRate : 44100;
            channels = cfg.channels == 1 ? 1 : 2;
            MediaFormat fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels);
            if (cfg.asc != null && cfg.asc.length > 0) {
                ByteBuffer b = ByteBuffer.allocateDirect(cfg.asc.length);
                b.put(cfg.asc);
                b.flip();
                fmt.setByteBuffer("csd-0", b);
            }
            codec = MediaCodec.createDecoderByType("audio/mp4a-latm");
            codec.configure(fmt, null, null, 0);
            codec.start();

            int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int minBuf = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 16384;
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(mask)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf * 2, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.play();
            configured = true;
            Log.i("FYAudio", "audio ready " + sampleRate + "Hz " + channels + "ch");
            listener.onStatus("音频就绪 " + sampleRate + "Hz");
        } catch (Throwable t) {
            Log.w("FYAudio", "configure failed: " + t);
            listener.onStatus("音频解码器不可用: " + t);
            releaseAll();
        }
    }

    private void feed(Item it) {
        MediaCodec c = codec;
        if (c == null || !configured || it.data == null) return;
        int idx;
        try {
            idx = c.dequeueInputBuffer(5000);
        } catch (Throwable t) {
            releaseAll();
            return;
        }
        if (idx < 0) {
            dropped++;
            return;
        }
        try {
            ByteBuffer buf = c.getInputBuffer(idx);
            if (buf == null) return;
            buf.clear();
            int n = Math.min(it.data.length, buf.capacity());
            buf.put(it.data, 0, n);
            c.queueInputBuffer(idx, 0, n, it.pts, 0);
            fed++;
        } catch (Throwable t) {
            Log.w("FYAudio", "feed: " + t);
            releaseAll();
        }
    }

    private void drain() {
        MediaCodec c = codec;
        AudioTrack t = track;
        if (c == null || !configured || t == null) return;
        while (true) {
            int out;
            try {
                out = c.dequeueOutputBuffer(info, 0);
            } catch (Throwable e) {
                releaseAll();
                return;
            }
            if (out >= 0) {
                try {
                    ByteBuffer buf = c.getOutputBuffer(out);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        byte[] pcm = new byte[info.size];
                        buf.get(pcm, 0, info.size);
                        t.write(pcm, 0, info.size);
                        rendered++;
                    }
                } catch (Throwable ignored) {
                } finally {
                    try {
                        c.releaseOutputBuffer(out, false);
                    } catch (Throwable ignored) {
                    }
                }
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i("FYAudio", "out fmt " + c.getOutputFormat());
            } else {
                return;
            }
        }
    }

    private void releaseAll() {
        configured = false;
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
        AudioTrack t = track;
        track = null;
        if (t != null) {
            try {
                t.stop();
            } catch (Throwable ignored) {
            }
            try {
                t.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
