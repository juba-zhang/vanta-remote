package com.vanta.remote.host

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection

/**
 * 被控端系统声音采集（免 root）：Android 10+ 的 AudioPlaybackCapture。
 *
 * 需要用户在控制端/被控端点开「收听本机声音」时授权投屏，拿到 MediaProjection 后
 * 用它构造 AudioPlaybackCaptureConfiguration，只能录到 USAGE_MEDIA / USAGE_GAME 这类
 * 可被捕获的音频（通话、闹钟等受保护音频录不到，这是系统限制）。
 *
 * PCM 采集后走 AAC-LC 硬编，直接复用会话的 T_AUDIO_CONFIG / T_AUDIO_DATA 通道。
 */
class PlaybackAudio(private val projection: MediaProjection, private val sink: Sink) {

    interface Sink {
        fun onConfig(sampleRate: Int, channels: Int, asc: ByteArray)
        fun onFrame(frame: ByteArray, ptsUs: Long)
        fun onLog(msg: String)
    }

    companion object {
        private const val SR = 44100
        private const val CH = 2
        private const val BITRATE = 128000
    }

    @Volatile
    private var running = false
    @Volatile
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        val t = Thread(Runnable { loop() }, "vanta-sys-audio")
        t.isDaemon = true
        thread = t
        t.start()
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    fun isRunning(): Boolean = running

    private fun loop() {
        var rec: AudioRecord? = null
        var codec: MediaCodec? = null
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
            val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SR)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(minBuf * 2, SR / 10 * 4))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
            if (r.state != AudioRecord.STATE_INITIALIZED) {
                sink.onLog("系统声音采集初始化失败（设备可能不支持 PlaybackCapture）")
                try { r.release() } catch (_: Throwable) { }
                return
            }
            rec = r

            val outFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SR, CH)
            outFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            outFmt.setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            outFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = c
            c.configure(outFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()

            r.startRecording()
            var configSent = false
            val info = MediaCodec.BufferInfo()
            val pcm = ByteArray(8192)
            sink.onLog("系统声音采集已启动（免 root，PlaybackCapture）")
            while (running) {
                val n = r.read(pcm, 0, pcm.size)
                if (n <= 0) continue
                val inIdx = c.dequeueInputBuffer(10000)
                if (inIdx >= 0) {
                    val ib = c.getInputBuffer(inIdx)
                    if (ib != null) {
                        ib.clear()
                        ib.put(pcm, 0, n)
                        c.queueInputBuffer(inIdx, 0, n, System.nanoTime() / 1000, 0)
                    }
                }
                while (true) {
                    val outIdx = c.dequeueOutputBuffer(info, 0)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!configSent) {
                            val csd = c.outputFormat.getByteBuffer("csd-0")
                            if (csd != null) {
                                val asc = ByteArray(csd.remaining())
                                csd.get(asc)
                                configSent = true
                                sink.onConfig(SR, CH, asc)
                            }
                        }
                        continue
                    }
                    if (outIdx < 0) break
                    val ob = c.getOutputBuffer(outIdx)
                    if (ob != null && info.size > 0 &&
                            (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val f = ByteArray(info.size)
                        ob.position(info.offset)
                        ob.get(f)
                        sink.onFrame(f, info.presentationTimeUs)
                    }
                    try { c.releaseOutputBuffer(outIdx, false) } catch (_: Throwable) { }
                }
            }
        } catch (t: Throwable) {
            sink.onLog("系统声音采集异常: " + t.message)
        } finally {
            try { rec?.stop() } catch (_: Throwable) { }
            try { rec?.release() } catch (_: Throwable) { }
            try { codec?.stop() } catch (_: Throwable) { }
            try { codec?.release() } catch (_: Throwable) { }
            sink.onLog("系统声音采集已停止")
        }
    }
}
