package com.vanta.remote.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log

import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 控制端音频播放：AAC-LC 硬件解码 -> AudioTrack 直出。
 *
 * 被控端把系统声音（REMOTE_SUBMIX）编成裸 AAC 帧发过来，这里解码成 PCM 交给 AudioTrack。
 * 和 VideoPlayer 一样，所有 MediaCodec 调用都锁在解码线程上，主线程只入队。
 */
class AudioPlayer(private val listener: Listener) {

    fun interface Listener {
        fun onStatus(msg: String)
    }

    private companion object {
        const val MSG_CONFIG = 1
        const val MSG_FRAME = 2
    }

    private class Item {
        var kind = 0
        var sampleRate = 0
        var channels = 0
        var asc: ByteArray? = null
        var data: ByteArray? = null
        var pts = 0L
    }

    private val queue = LinkedBlockingQueue<Item>(256)
    private val info = MediaCodec.BufferInfo()

    @Volatile
    private var running = false

    private var thread: Thread? = null

    private var codec: MediaCodec? = null
    private var track: AudioTrack? = null
    private var configured = false
    private var sampleRate = 44100
    private var channels = 2
    private var fed = 0L
    private var rendered = 0L
    private var dropped = 0

    fun start() {
        if (running) return
        running = true
        val t = Thread({
            loop()
        }, "fy-audio-dec")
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
            try {
                t.join(600)
            } catch (_: InterruptedException) {
            }
        }
        releaseAll()
    }

    fun config(sampleRate: Int, channels: Int, asc: ByteArray?) {
        val item = Item()
        item.kind = MSG_CONFIG
        item.sampleRate = sampleRate
        item.channels = channels
        item.asc = asc
        queue.clear()
        queue.offer(item)
    }

    fun frame(aac: ByteArray?, pts: Long) {
        val item = Item()
        item.kind = MSG_FRAME
        item.data = aac
        item.pts = pts
        if (!queue.offer(item)) dropped++
    }

    fun rendered(): Long {
        return rendered
    }

    private fun loop() {
        while (running) {
            var item: Item? = null
            try {
                item = queue.poll(30, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            }
            try {
                if (item != null) {
                    if (item.kind == MSG_CONFIG) configure(item)
                    else feed(item)
                }
                drain()
            } catch (t: Throwable) {
                Log.w("FYAudio", "loop: " + t)
                listener.onStatus("音频异常: " + t)
                releaseAll()
            }
        }
        releaseAll()
    }

    private fun configure(cfg: Item) {
        releaseAll()
        try {
            sampleRate = if (cfg.sampleRate > 0) cfg.sampleRate else 44100
            channels = if (cfg.channels == 1) 1 else 2
            val fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels)
            val asc = cfg.asc
            if (asc != null && asc.isNotEmpty()) {
                val b = ByteBuffer.allocateDirect(asc.size)
                b.put(asc)
                b.flip()
                fmt.setByteBuffer("csd-0", b)
            }
            val c = MediaCodec.createDecoderByType("audio/mp4a-latm")
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            var minBuf = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) minBuf = 16384
            val built = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build())
                .setBufferSizeInBytes(Math.max(minBuf * 2, 16384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = built
            built.play()
            configured = true
            Log.i("FYAudio", "audio ready " + sampleRate + "Hz " + channels + "ch")
            listener.onStatus("音频就绪 " + sampleRate + "Hz")
        } catch (t: Throwable) {
            Log.w("FYAudio", "configure failed: " + t)
            listener.onStatus("音频解码器不可用: " + t)
            releaseAll()
        }
    }

    private fun feed(item: Item) {
        val c = codec
        val data = item.data
        if (c == null || !configured || data == null) return
        var idx = 0
        try {
            idx = c.dequeueInputBuffer(5000)
        } catch (_: Throwable) {
            releaseAll()
            return
        }
        if (idx < 0) {
            dropped++
            return
        }
        try {
            val buf = c.getInputBuffer(idx) ?: return
            buf.clear()
            val n = Math.min(data.size, buf.capacity())
            buf.put(data, 0, n)
            c.queueInputBuffer(idx, 0, n, item.pts, 0)
            fed++
        } catch (t: Throwable) {
            Log.w("FYAudio", "feed: " + t)
            releaseAll()
        }
    }

    private fun drain() {
        val c = codec
        val t = track
        if (c == null || !configured || t == null) return
        while (true) {
            var out = 0
            try {
                out = c.dequeueOutputBuffer(info, 0)
            } catch (_: Throwable) {
                releaseAll()
                return
            }
            if (out >= 0) {
                try {
                    val buf = c.getOutputBuffer(out)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        val pcm = ByteArray(info.size)
                        buf.get(pcm, 0, info.size)
                        t.write(pcm, 0, info.size)
                        rendered++
                    }
                } catch (_: Throwable) {
                } finally {
                    try {
                        c.releaseOutputBuffer(out, false)
                    } catch (_: Throwable) {
                    }
                }
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i("FYAudio", "out fmt " + c.outputFormat)
            } else {
                return
            }
        }
    }

    private fun releaseAll() {
        configured = false
        val c = codec
        codec = null
        if (c != null) {
            try {
                c.stop()
            } catch (_: Throwable) {
            }
            try {
                c.release()
            } catch (_: Throwable) {
            }
        }
        val t = track
        track = null
        if (t != null) {
            try {
                t.stop()
            } catch (_: Throwable) {
            }
            try {
                t.release()
            } catch (_: Throwable) {
            }
        }
    }
}
