package com.vanta.remote.root

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.view.Display
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * 根代理侧的 JPEG 抓屏。
 *
 * 给没有硬件解码能力的对端（PC 客户端、纯 Java 环境）用：
 * 虚拟屏 → ImageReader 拿 RGBA 帧 → Bitmap → JPEG 字节，直接当图片画出来即可，不需要任何解码器。
 *
 * 代价是带宽：1600x900、质量 60 的 JPEG 一帧约 100–200 KB，只适合局域网或有线中继。
 * 有 H.264/H.265 硬件解码的对端仍走 ScreenEncoder 那条路。
 */
class JpegCapturer(private val sink: Sink) {

    interface Sink {
        fun onFrame(jpeg: ByteArray, width: Int, height: Int, ptsUs: Long)

        fun onLog(msg: String)
    }

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var handler: Handler? = null

    @Volatile
    private var running = false
    @Volatile
    private var quality = 60
    @Volatile
    private var minIntervalMs = 90L // 约 11fps 上限
    @Volatile
    private var lastFrameAt = 0L
    @Volatile
    private var ptsBase = System.nanoTime() / 1000L

    fun isRunning(): Boolean {
        return running
    }

    fun setQuality(q: Int) {
        if (q >= 20 && q <= 95) {
            quality = q
        }
    }

    fun setMaxFps(fps: Int) {
        val f = if (fps < 1) 1 else Math.min(fps, 30)
        minIntervalMs = 1000L / f
    }

    fun start(width: Int, height: Int): Boolean {
        if (running) {
            return true
        }
        try {
            val ctx = ActivityThreadHolder.context()
            if (ctx == null) {
                sink.onLog("拿不到系统 Context，JPEG 抓屏不可用")
                return false
            }
            val dm = ctx.getSystemService(android.content.Context.DISPLAY_SERVICE) as? DisplayManager
            if (dm == null) {
                return false
            }

            val size = screenSize(dm)
            val w = if (width > 0) width else size[0]
            val h = if (height > 0) height else size[1]
            if (w <= 0 || h <= 0) {
                return false
            }

            handler = Handler(android.os.Looper.getMainLooper())
            val rd = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = rd
            rd.setOnImageAvailableListener(object : ImageReader.OnImageAvailableListener {
                override fun onImageAvailable(r: ImageReader) {
                    handleImage(r)
                }
            }, handler)

            var dpi = 160
            try {
                val metrics = android.util.DisplayMetrics()
                dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
                if (metrics.densityDpi > 0) {
                    dpi = metrics.densityDpi
                }
            } catch (ignored: Throwable) {
            }

            val vd = dm.createVirtualDisplay(
                "vanta-jpeg", w, h, dpi,
                rd.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR or DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
            )
            display = vd
            if (vd == null) {
                sink.onLog("JPEG 虚拟屏创建失败（可能缺少 CAPTURE_VIDEO_OUTPUT 权限）")
                release()
                return false
            }
            running = true
            ptsBase = System.nanoTime() / 1000L
            sink.onLog("JPEG 抓屏已启动 " + w + "x" + h + "，质量 " + quality)
            return true
        } catch (t: Throwable) {
            sink.onLog("JPEG 抓屏启动失败: " + t)
            release()
            return false
        }
    }

    private fun screenSize(dm: DisplayManager): IntArray {
        try {
            val p = android.graphics.Point()
            dm.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p)
            return intArrayOf(p.x, p.y)
        } catch (t: Throwable) {
            return intArrayOf(1080, 1920)
        }
    }

    private fun handleImage(r: ImageReader) {
        var img: Image? = null
        try {
            img = r.acquireLatestImage()
            if (img == null) {
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastFrameAt < minIntervalMs) {
                return // 限帧
            }
            lastFrameAt = now

            val w = img.width
            val h = img.height
            val plane: Image.Plane = img.planes[0]
            val buf: ByteBuffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride

            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            if (rowStride == w * pixelStride) {
                bmp.copyPixelsFromBuffer(buf)
            } else {
                // 行间有 padding：逐行拷贝
                val row = ByteArray(w * pixelStride)
                val all = ByteArray(w * h * pixelStride)
                val srcRow = w * pixelStride
                buf.position(0)
                for (y in 0 until h) {
                    buf.position(y * rowStride)
                    buf.get(row, 0, srcRow)
                    System.arraycopy(row, 0, all, y * srcRow, srcRow)
                }
                val packed = ByteBuffer.wrap(all)
                bmp.copyPixelsFromBuffer(packed)
            }

            val bo = ByteArrayOutputStream(96 * 1024)
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bo)
            bmp.recycle()
            val data = bo.toByteArray()
            val pts = System.nanoTime() / 1000L - ptsBase
            sink.onFrame(data, w, h, pts)
        } catch (t: Throwable) {
            sink.onLog("JPEG 帧处理失败: " + t)
        } finally {
            if (img != null) {
                try {
                    img.close()
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    fun stop() {
        running = false
        release()
        sink.onLog("JPEG 抓屏已停止")
    }

    private fun release() {
        running = false
        val d = display
        display = null
        if (d != null) {
            try {
                d.release()
            } catch (ignored: Throwable) {
            }
        }
        val r = reader
        reader = null
        if (r != null) {
            try {
                r.close()
            } catch (ignored: Throwable) {
            }
        }
    }
}
