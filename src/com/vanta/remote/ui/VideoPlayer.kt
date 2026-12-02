package com.vanta.remote.ui

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface

import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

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
class VideoPlayer(private val listener: Listener) {

    interface Listener {
        fun onVideoSize(w: Int, h: Int, rotation: Int)

        fun onStatus(msg: String)
    }

    private companion object {
        const val MSG_CONFIG = 1
        const val MSG_FRAME = 2
    }

    private class Item {
        var kind = 0
        var codec = 0
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        lateinit var data: ByteArray
        var w = 0
        var h = 0
        var rotation = 0
        var pts = 0L
    }

    private val queue = LinkedBlockingQueue<Item>(48)
    private val bufferInfo = MediaCodec.BufferInfo()

    @Volatile
    private var surface: Surface? = null

    @Volatile
    private var running = false

    private var thread: Thread? = null

    /** 只在解码线程访问 */
    private var codec: MediaCodec? = null
    private var configured = false
    private var lastW = -1
    private var lastH = -1
    private var lastCodec = -1
    private var rendered = 0L
    private var fed = 0L
    private var droppedFrames = 0L

    /** 线程间共享：最近一次配置，供 attachSurface 触发重建 */
    @Volatile
    private var pendingConfig: Item? = null

    /** 解码线程专用：当前解码器绑定的 Surface */
    private var configuredSurface: Surface? = null

    /** Surface 就绪/变化时调用（主线程）。 */
    fun attachSurface(s: Surface?) {
        surface = s
        val cfg = pendingConfig
        if (cfg != null) queue.offer(cfg)
    }

    fun detachSurface() {
        surface = null
    }

    fun start() {
        if (running) return
        running = true
        val t = Thread({
            loop()
        }, "fy-decode")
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
                t.join(800)
            } catch (_: InterruptedException) {
            }
        }
    }

    /** 新配置（编码格式/分辨率/旋转/csd 变化）。 */
    fun config(codec: Int, sps: ByteArray?, pps: ByteArray?, w: Int, h: Int, rotation: Int) {
        val item = Item()
        item.kind = MSG_CONFIG
        item.codec = codec
        item.sps = sps
        item.pps = pps
        item.w = w
        item.h = h
        item.rotation = rotation
        queue.clear()
        queue.offer(item)
    }

    fun frame(avcc: ByteArray, pts: Long) {
        val item = Item()
        item.kind = MSG_FRAME
        item.data = avcc
        item.pts = pts
        if (!queue.offer(item)) droppedFrames++
    }

    fun dropped(): Long {
        return droppedFrames
    }

    fun rendered(): Long {
        return rendered
    }

    private fun loop() {
        while (running) {
            var item: Item? = null
            try {
                item = queue.poll(20, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            }
            try {
                if (item != null) {
                    if (item.kind == MSG_CONFIG) {
                        pendingConfig = item
                        configure(item)
                    } else {
                        feed(item)
                    }
                }
                drain()
            } catch (t: Throwable) {
                Log.e("FYVid", "loop error", t)
                listener.onStatus("解码异常: " + t)
                releaseCodec()
            }
        }
        releaseCodec()
    }

    private fun configure(cfg: Item) {
        val s = surface
        if (s == null || !s.isValid) return
        val sizeChanged = cfg.w != lastW || cfg.h != lastH || cfg.codec != lastCodec
        val surfaceChanged = s != configuredSurface
        if (configured && codec != null && !sizeChanged && !surfaceChanged) return

        releaseCodec()

        // 先按「低延迟 + direct CSD」配置，个别解码器不认就降级重试
        if (tryConfigure(cfg, true)) return
        if (tryConfigure(cfg, false)) return

        listener.onStatus("解码器不可用（该设备可能缺少 " + (if (cfg.codec == 1) "HEVC" else "AVC") + " 解码器）")
    }

    private fun tryConfigure(cfg: Item, lowLatency: Boolean): Boolean {
        var c: MediaCodec? = null
        try {
            val mime = if (cfg.codec == 1) "video/hevc" else "video/avc"
            val format = MediaFormat.createVideoFormat(mime,
                if (cfg.w > 0) cfg.w else 720, if (cfg.h > 0) cfg.h else 1280)
            format.setByteBuffer("csd-0", csdBuffer(cfg.sps))
            val pps = cfg.pps
            if (cfg.codec != 1 && pps != null && pps.isNotEmpty()) {
                format.setByteBuffer("csd-1", csdBuffer(pps))
            }
            if (lowLatency) {
                try {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                } catch (_: Throwable) {
                }
            }
            val created = MediaCodec.createDecoderByType(mime)
            c = created
            created.configure(format, surface, null, 0)
            created.start()
            codec = created
            configured = true
            configuredSurface = surface
            lastW = cfg.w
            lastH = cfg.h
            lastCodec = cfg.codec
            Log.i("FYVid", "decoder ready " + mime + " " + cfg.w + "x" + cfg.h + " lowLatency=" + lowLatency)
            listener.onVideoSize(cfg.w, cfg.h, cfg.rotation)
            listener.onStatus("解码器就绪 " + cfg.w + "x" + cfg.h)
            return true
        } catch (t: Throwable) {
            Log.w("FYVid", "configure failed lowLatency=" + lowLatency + " : " + t)
            configured = false
            val failed = c
            if (failed != null) {
                try {
                    failed.release()
                } catch (_: Throwable) {
                }
            }
            return false
        }
    }

    /** 裸 NAL -> 带 00 00 00 01 起始码的 direct buffer。 */
    private fun csdBuffer(nal: ByteArray?): ByteBuffer {
        val src = nal ?: ByteArray(0)
        val hasStartCode = src.size >= 3 && src[0] == 0.toByte() && src[1] == 0.toByte() && src[2] == 1.toByte()
        val prefix = if (hasStartCode) 0 else 4
        val buf = ByteBuffer.allocateDirect(src.size + prefix)
        if (prefix == 4) {
            buf.put(0.toByte()).put(0.toByte()).put(0.toByte()).put(1.toByte())
        }
        buf.put(src)
        buf.flip()
        return buf
    }

    private fun feed(item: Item) {
        val c = codec
        if (c == null || !configured) return
        var idx = 0
        try {
            idx = c.dequeueInputBuffer(5000)
        } catch (_: Throwable) {
            releaseCodec()
            return
        }
        if (idx < 0) {
            droppedFrames++

            return
        }
        try {
            val buf = c.getInputBuffer(idx) ?: return
            buf.clear()
            if (item.data.size > buf.capacity()) {
                // 极少见：AU 比输入缓冲区大，丢弃这一帧让解码器继续工作
                c.queueInputBuffer(idx, 0, 0, item.pts, 0)
                droppedFrames++
                return
            }
            buf.put(item.data)
            c.queueInputBuffer(idx, 0, item.data.size, item.pts, 0)
            fed++
        } catch (t: Throwable) {
            Log.w("FYVid", "feed failed: " + t)
            releaseCodec()
        }
    }

    private fun drain() {
        val c = codec
        if (c == null || !configured) return
        while (true) {
            var out = 0
            try {
                out = c.dequeueOutputBuffer(bufferInfo, 0)
            } catch (_: Throwable) {
                releaseCodec()
                return
            }
            if (out >= 0) {
                try {
                    c.releaseOutputBuffer(out, true)
                    rendered++
                    if (rendered % 300 == 0L) Log.i("FYVid", "rendered=" + rendered)
                } catch (_: Throwable) {
                }
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i("FYVid", "output format " + c.outputFormat)
            } else {
                return
            }
        }
    }

    private fun releaseCodec() {
        configured = false
        configuredSurface = null
        lastW = -1
        lastH = -1
        lastCodec = -1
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
    }
}
