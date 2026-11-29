package com.vanta.remote.root;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaRecorder;

import java.nio.ByteBuffer;

/**
 * 根代理侧的音频采集：AudioRecord(REMOTE_SUBMIX) 抓系统输出，AAC-LC 硬件编码。
 *
 * REMOTE_SUBMIX 是「把系统正在播放的声音再送一份到这里」的虚拟声源，
 * 需要 CAPTURE_AUDIO_OUTPUT 这类系统权限；app_process 以 root 跑时能拿到。
 *
 * 编码输出是裸 AAC-LC 帧（不含 ADTS 头），配置走 csd-0 里的 AudioSpecificConfig，
 * 控制端解码后用 AudioTrack 直接播。
 */
public final class AudioEncoder {

    public interface Sink {
        void onConfig(int sampleRate, int channels, byte[] asc);

        void onFrame(byte[] frame, long ptsUs);

        void onLog(String msg);
    }

    private final Sink sink;

    private volatile boolean running;
    private Thread thread;
    private volatile int sampleRate = 44100;
    private volatile int channels = 2;
    private volatile int bitrate = 96000;

    public AudioEncoder(Sink sink) {
        this.sink = sink;
    }

    public boolean isRunning() {
        return running;
    }

    public void start(int sampleRate, int channels) {
        if (running) return;
        this.sampleRate = sampleRate > 0 ? sampleRate : 44100;
        this.channels = channels == 1 ? 1 : 2;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "vanta-audio");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
    }

    private void loop() {
        AudioRecord record = null;
        MediaCodec codec = null;
        try {
            int mask = channels == 1 ? AudioFormat.CHANNEL_IN_MONO : AudioFormat.CHANNEL_IN_STEREO;
            int minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 4096;
            int bufSize = Math.max(minBuf * 4, 16384);

            AudioFormat af = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build();
            record = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
                    .setAudioFormat(af)
                    .setBufferSizeInBytes(bufSize)
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                sink.onLog("音频采集初始化失败（REMOTE_SUBMIX 不可用或没有权限）");
                return;
            }

            MediaFormat fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels);
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();

            record.startRecording();
            sink.onLog("音频采集启动 " + sampleRate + "Hz " + channels + "ch AAC");

            byte[] pcm = new byte[bufSize];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long startAt = System.nanoTime() / 1000L;

            while (running) {
                int n = record.read(pcm, 0, pcm.length);
                if (n > 0) {
                    feed(codec, pcm, n, System.nanoTime() / 1000L - startAt);
                }
                drain(codec, info);
            }
        } catch (Throwable t) {
            if (running) sink.onLog("音频采集异常: " + t);
        } finally {
            if (record != null) {
                try {
                    record.stop();
                } catch (Throwable ignored) {
                }
                try {
                    record.release();
                } catch (Throwable ignored) {
                }
            }
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Throwable ignored) {
                }
                try {
                    codec.release();
                } catch (Throwable ignored) {
                }
            }
            sink.onLog("音频采集已停止");
        }
    }

    private void feed(MediaCodec codec, byte[] pcm, int len, long ptsUs) {
        try {
            int idx = codec.dequeueInputBuffer(10000);
            if (idx < 0) return;
            ByteBuffer buf = codec.getInputBuffer(idx);
            if (buf == null) return;
            buf.clear();
            int n = Math.min(len, buf.capacity());
            buf.put(pcm, 0, n);
            codec.queueInputBuffer(idx, 0, n, ptsUs, 0);
        } catch (Throwable ignored) {
        }
    }

    private void drain(MediaCodec codec, MediaCodec.BufferInfo info) {
        while (true) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 0);
            } catch (Throwable t) {
                return;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emitConfig(codec.getOutputFormat());
                continue;
            }
            if (idx < 0) return;
            try {
                ByteBuffer buf = codec.getOutputBuffer(idx);
                if (buf != null && info.size > 0
                        && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    byte[] data = new byte[info.size];
                    buf.position(info.offset);
                    buf.get(data, 0, info.size);
                    sink.onFrame(data, info.presentationTimeUs);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    codec.releaseOutputBuffer(idx, false);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void emitConfig(MediaFormat f) {
        try {
            byte[] asc = null;
            if (f.containsKey("csd-0")) {
                ByteBuffer b = f.getByteBuffer("csd-0");
                if (b != null) {
                    asc = new byte[b.remaining()];
                    b.get(asc);
                }
            }
            sink.onConfig(sampleRate, channels, asc);
        } catch (Throwable t) {
            sink.onLog("读取音频参数失败: " + t);
        }
    }
}
