package com.vanta.remote.root;

import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.view.Display;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * 根代理侧的 JPEG 抓屏。
 *
 * 给没有硬件解码能力的对端（PC 客户端、纯 Java 环境）用：
 * 虚拟屏 → ImageReader 拿 RGBA 帧 → Bitmap → JPEG 字节，直接当图片画出来即可，不需要任何解码器。
 *
 * 代价是带宽：1600x900、质量 60 的 JPEG 一帧约 100–200 KB，只适合局域网或有线中继。
 * 有 H.264/H.265 硬件解码的对端仍走 ScreenEncoder 那条路。
 */
public final class JpegCapturer {

    public interface Sink {
        void onFrame(byte[] jpeg, int width, int height, long ptsUs);

        void onLog(String msg);
    }

    private final Sink sink;

    private ImageReader reader;
    private VirtualDisplay display;
    private Handler handler;
    private volatile boolean running;
    private volatile int quality = 60;
    private volatile long minIntervalMs = 90; // 约 11fps 上限
    private volatile long lastFrameAt;
    private volatile long ptsBase = System.nanoTime() / 1000L;

    public JpegCapturer(Sink sink) {
        this.sink = sink;
    }

    public boolean isRunning() {
        return running;
    }

    public void setQuality(int q) {
        if (q >= 20 && q <= 95) quality = q;
    }

    public void setMaxFps(int fps) {
        int f = fps < 1 ? 1 : Math.min(fps, 30);
        minIntervalMs = 1000L / f;
    }

    public boolean start(int width, int height) {
        if (running) return true;
        try {
            android.content.Context ctx = ActivityThreadHolder.context();
            if (ctx == null) {
                sink.onLog("拿不到系统 Context，JPEG 抓屏不可用");
                return false;
            }
            DisplayManager dm = (DisplayManager) ctx.getSystemService(
                    android.content.Context.DISPLAY_SERVICE);
            if (dm == null) return false;

            int[] size = screenSize(dm);
            int w = width > 0 ? width : size[0];
            int h = height > 0 ? height : size[1];
            if (w <= 0 || h <= 0) return false;

            handler = new Handler(android.os.Looper.getMainLooper());
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    handleImage(r);
                }
            }, handler);

            int dpi = 160;
            try {
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics);
                if (metrics.densityDpi > 0) dpi = metrics.densityDpi;
            } catch (Throwable ignored) {
            }

            display = dm.createVirtualDisplay("vanta-jpeg", w, h, dpi,
                    reader.getSurface(),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC);
            if (display == null) {
                sink.onLog("JPEG 虚拟屏创建失败（可能缺少 CAPTURE_VIDEO_OUTPUT 权限）");
                release();
                return false;
            }
            running = true;
            ptsBase = System.nanoTime() / 1000L;
            sink.onLog("JPEG 抓屏已启动 " + w + "x" + h + "，质量 " + quality);
            return true;
        } catch (Throwable t) {
            sink.onLog("JPEG 抓屏启动失败: " + t);
            release();
            return false;
        }
    }

    private int[] screenSize(DisplayManager dm) {
        try {
            android.graphics.Point p = new android.graphics.Point();
            dm.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
            return new int[]{p.x, p.y};
        } catch (Throwable t) {
            return new int[]{1080, 1920};
        }
    }

    private void handleImage(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = System.currentTimeMillis();
            if (now - lastFrameAt < minIntervalMs) return; // 限帧
            lastFrameAt = now;

            int w = img.getWidth();
            int h = img.getHeight();
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();

            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            if (rowStride == w * pixelStride) {
                bmp.copyPixelsFromBuffer(buf);
            } else {
                // 行间有 padding：逐行拷贝
                byte[] row = new byte[w * pixelStride];
                byte[] all = new byte[w * h * pixelStride];
                int srcRow = w * pixelStride;
                buf.position(0);
                for (int y = 0; y < h; y++) {
                    buf.position(y * rowStride);
                    buf.get(row, 0, srcRow);
                    System.arraycopy(row, 0, all, y * srcRow, srcRow);
                }
                ByteBuffer packed = ByteBuffer.wrap(all);
                bmp.copyPixelsFromBuffer(packed);
            }

            ByteArrayOutputStream bo = new ByteArrayOutputStream(96 * 1024);
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bo);
            bmp.recycle();
            byte[] data = bo.toByteArray();
            long pts = System.nanoTime() / 1000L - ptsBase;
            sink.onFrame(data, w, h, pts);
        } catch (Throwable t) {
            sink.onLog("JPEG 帧处理失败: " + t);
        } finally {
            if (img != null) {
                try {
                    img.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public void stop() {
        running = false;
        release();
        sink.onLog("JPEG 抓屏已停止");
    }

    private void release() {
        running = false;
        VirtualDisplay d = display;
        display = null;
        if (d != null) {
            try {
                d.release();
            } catch (Throwable ignored) {
            }
        }
        ImageReader r = reader;
        reader = null;
        if (r != null) {
            try {
                r.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
