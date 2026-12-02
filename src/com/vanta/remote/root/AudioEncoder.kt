package com.vanta.remote.root

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import java.nio.ByteBuffer

/**
 * 根代理侧的音频采集：AudioRecord(REMOTE_SUBMIX) 抓系统输出，AAC-LC 硬件编码。
 *
 * REMOTE_SUBMIX 是「把系统正在播放的声音再送一份到这里」的虚拟声源，
 * 需要 CAPTURE_AUDIO_OUTPUT 这类系统权限；app_process 以 root 跑时能拿到。
 *
 * 编码输出是裸 AAC-LC 帧（不含 ADTS 头），配置走 csd-0 里的 AudioSpecificConfig，
 * 控制端解码后用 AudioTrack 直接播。
 */
class AudioEncoder(private val sink: Sink) {

    interface Sink {
        fun onConfig(sampleRate: Int, channels: Int, asc: ByteArray?)

        fun onFrame(frame: ByteArray, ptsUs: Long)

        fun onLog(msg: String)
    }

    @Volatile
    private var running = false
    private var thread: Thread? = null

    @Volatile
    private var sampleRate = 44100
    @Volatile
    private var channels = 2
    @Volatile
    private var bitrate = 96000

    fun isRunning(): Boolean {
        return running
    }

    fun start(sampleRate: Int, channels: Int) {
        if (running) {
            return
        }
        this.sampleRate = if (sampleRate > 0) sampleRate else 44100
        this.channels = if (channels == 1) 1 else 2
        running = true
        val t = Thread(Runnable { loop() }, "vanta-audio")
        t.isDaemon = true
        thread = t
        t.start()
    }

    fun stop() {
        running = false
        val t = thread
        thread = null
        if (t != null) {
            t.interrupt()
        }
    }

    private fun loop() {
        var record: AudioRecord? = null
        var codec: MediaCodec? = null
        try {
            val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
            var minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) {
                minBuf = 4096
            }
            val bufSize = Math.max(minBuf * 4, 16384)

            val af = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(mask)
                .build()
            val rec = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
                .setAudioFormat(af)
                .setBufferSizeInBytes(bufSize)
                .build()
            record = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                sink.onLog("音频采集初始化失败（REMOTE_SUBMIX 不可用或没有权限）")
                return
            }

            val fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val c = MediaCodec.createEncoderByType("audio/mp4a-latm")
            codec = c
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()

            rec.startRecording()
            sink.onLog("音频采集启动 " + sampleRate + "Hz " + channels + "ch AAC")

            val pcm = ByteArray(bufSize)
            val info = MediaCodec.BufferInfo()
            val startAt = System.nanoTime() / 1000L

            while (running) {
                val n = rec.read(pcm, 0, pcm.size)
                if (n > 0) {
                    feed(c, pcm, n, System.nanoTime() / 1000L - startAt)
                }
                drain(c, info)
            }
        } catch (t: Throwable) {
            if (running) {
                sink.onLog("音频采集异常: " + t)
            }
        } finally {
            if (record != null) {
                try {
                    record.stop()
                } catch (ignored: Throwable) {
                }
                try {
                    record.release()
                } catch (ignored: Throwable) {
                }
            }
            if (codec != null) {
                try {
                    codec.stop()
                } catch (ignored: Throwable) {
                }
                try {
                    codec.release()
                } catch (ignored: Throwable) {
                }
            }
            sink.onLog("音频采集已停止")
        }
    }

    private fun feed(codec: MediaCodec, pcm: ByteArray, len: Int, ptsUs: Long) {
        try {
            val idx = codec.dequeueInputBuffer(10000L)
            if (idx < 0) {
                return
            }
            val buf: ByteBuffer? = codec.getInputBuffer(idx)
            if (buf == null) {
                return
            }
            buf.clear()
            val n = Math.min(len, buf.capacity())
            buf.put(pcm, 0, n)
            codec.queueInputBuffer(idx, 0, n, ptsUs, 0)
        } catch (ignored: Throwable) {
        }
    }

    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            var idx = 0
            try {
                idx = codec.dequeueOutputBuffer(info, 0L)
            } catch (t: Throwable) {
                return
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emitConfig(codec.outputFormat)
                continue
            }
            if (idx < 0) {
                return
            }
            try {
                val buf = codec.getOutputBuffer(idx)
                if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val data = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(data, 0, info.size)
                    sink.onFrame(data, info.presentationTimeUs)
                }
            } catch (ignored: Throwable) {
            } finally {
                try {
                    codec.releaseOutputBuffer(idx, false)
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    private fun emitConfig(f: MediaFormat) {
        try {
            var asc: ByteArray? = null
            if (f.containsKey("csd-0")) {
                val b: ByteBuffer? = f.getByteBuffer("csd-0")
                if (b != null) {
                    asc = ByteArray(b.remaining())
                    b.get(asc)
                }
            }
            sink.onConfig(sampleRate, channels, asc)
        } catch (t: Throwable) {
            sink.onLog("读取音频参数失败: " + t)
        }
    }
}
