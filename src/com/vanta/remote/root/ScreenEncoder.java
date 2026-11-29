package com.vanta.remote.root;

import android.graphics.Rect;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Surface;
import android.view.SurfaceControl;

import com.vanta.remote.net.Proto;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * 根代理侧的屏幕采集：SurfaceControl 虚拟屏 + MediaCodec 硬件编码。
 *
 * 为什么要自己搭这套，而不是继续用 screenrecord：
 *  - screenrecord 只会 H.264，且分辨率只能用「整除」方式缩放；
 *  - 它单个进程最长 180 秒，到点必重启，重启瞬间画面会卡一下；
 *  - 我们以 root 身份跑在 app_process 里，能直接拿到 SurfaceControl 的隐藏 API，
 *    就能像 scrcpy 那样把一个「虚拟显示器」重新映射到编码器的输入 Surface 上。
 *
 * 虚拟屏尺寸 = 编码尺寸，投影把整块物理屏缩放进这个尺寸，
 * 所以「分频」只是换一个更小的编码尺寸，物理屏分辨率保持不变。
 *
 * 所有隐藏 API 都走反射，并对不同 Android 版本做多次尝试（Transaction 版本 / 静态方法版本）。
 */
public final class ScreenEncoder {

    public interface Sink {
        void onConfig(int codec, byte[] csd0, byte[] csd1, int width, int height);

        void onFrame(byte[] annexb, long ptsUs, boolean keyframe);

        void onLog(String msg);
    }

    private final Sink sink;

    private volatile boolean running;
    private Thread loopThread;
    private Thread watchThread;

    /* 只在采集线程 / 参数接口之间共享，用锁保护 MediaCodec 的变更 */
    private final Object codecLock = new Object();
    private MediaCodec codec;
    private Surface inputSurface;
    private IBinder displayToken;
    /** DisplayManager 建出来的虚拟屏（Android 14+ 主路径） */
    private Object virtualDisplay;

    private volatile int codecType = Proto.CODEC_AVC;
    private volatile int bitrate = 8000000;
    private volatile int divisor = 1;
    private volatile int screenW;
    private volatile int screenH;

    private volatile boolean keyframePending;
    private volatile boolean restartPending;

    public ScreenEncoder(Sink sink) {
        this.sink = sink;
    }

    public boolean isRunning() {
        return running;
    }

    public int codecType() {
        return codecType;
    }

    public int bitrate() {
        return bitrate;
    }

    public int divisor() {
        return divisor;
    }

    public void setDisplaySize(int w, int h) {
        if (w > 0 && h > 0) {
            screenW = w;
            screenH = h;
        }
    }

    /** 启动采集。codec: Proto.CODEC_AVC / CODEC_HEVC。 */
    public void start(int codecType, int bitrate, int divisor) {
        if (running) {
            setParams(bitrate, divisor);
            return;
        }
        this.codecType = codecType;
        this.bitrate = bitrate <= 0 ? 8000000 : bitrate;
        this.divisor = divisor <= 0 ? 1 : divisor;
        running = true;
        loopThread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "vanta-enc");
        loopThread.setDaemon(true);
        loopThread.start();
        watchThread = new Thread(new Runnable() {
            @Override
            public void run() {
                watch();
            }
        }, "vanta-enc-watch");
        watchThread.setDaemon(true);
        watchThread.start();
    }

    public void stop() {
        running = false;
        Thread t = watchThread;
        if (t != null) t.interrupt();
        watchThread = null;
        Thread l = loopThread;
        if (l != null) l.interrupt();
        loopThread = null;
        releaseAll();
    }

    public void setParams(int newBitrate, int newDivisor) {
        boolean divisorChanged = newDivisor > 0 && newDivisor != divisor;
        if (newBitrate > 0) bitrate = newBitrate;
        if (newDivisor > 0) divisor = newDivisor;
        if (divisorChanged) {
            restartPending = true;
        } else {
            applyBitrate();
        }
    }

    public void requestKeyFrame() {
        keyframePending = true;
    }

    private void applyBitrate() {
        MediaCodec c = codec;
        if (c == null) return;
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate);
            c.setParameters(b);
        } catch (Throwable t) {
            sink.onLog("调整码率失败: " + t);
        }
    }

    private int[] encodeSize() {
        int d = divisor <= 0 ? 1 : divisor;
        int sw = screenW;
        int sh = screenH;
        if (sw <= 0 || sh <= 0) {
            sw = 1080;
            sh = 1920;
        }
        int w = sw / d;
        int h = sh / d;
        // 编码器普遍要求偶数尺寸
        if ((w & 1) != 0) w--;
        if ((h & 1) != 0) h--;
        if (w < 160) w = 160;
        if (h < 160) h = 160;
        return new int[]{w, h};
    }

    private void loop() {
        int failures = 0;
        while (running) {
            try {
                encodeOnce();
                failures = 0;
            } catch (Throwable t) {
                if (running) {
                    failures++;
                    sink.onLog("采集失败(" + failures + "): " + t);
                }
            }
            if (!running) break;
            long sleep = failures == 0 ? 200L : Math.min(8000L, 500L * (1L << Math.min(failures, 4)));
            try {
                Thread.sleep(sleep);
            } catch (InterruptedException e) {
                break;
            }
        }
        sink.onLog("采集已停止");
    }

    private void encodeOnce() throws IOException {
        int[] size = encodeSize();
        int w = size[0];
        int h = size[1];
        String mime = Proto.mimeOf(codecType);

        MediaCodec c;
        try {
            c = MediaCodec.createEncoderByType(mime);
        } catch (Throwable t) {
            if (codecType == Proto.CODEC_HEVC) {
                sink.onLog("本机没有 H.265 硬件编码器，回退 H.264");
                codecType = Proto.CODEC_AVC;
                mime = "video/avc";
                c = MediaCodec.createEncoderByType(mime);
            } else {
                throw t;
            }
        }

        MediaFormat fmt = MediaFormat.createVideoFormat(mime, w, h);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        try {
            fmt.setInteger(MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
        } catch (Throwable ignored) {
        }

        synchronized (codecLock) {
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            inputSurface = c.createInputSurface();
            c.start();
            codec = c;
        }
        sink.onLog("采集启动 " + Proto.codecName(codecType) + " " + w + "x" + h
                + " @" + (bitrate / 1000) + " kbps");

        boolean displayOk = createDisplay(inputSurface, w, h);
        if (!displayOk) {
            sink.onLog("虚拟屏创建失败（系统可能禁用了 SurfaceControl 隐藏接口），采集不可用");
        }

        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long startAt = System.nanoTime() / 1000L;
        try {
            while (running) {
                if (restartPending) {
                    restartPending = false;
                    break;
                }
                if (keyframePending) {
                    keyframePending = false;
                    try {
                        Bundle b = new Bundle();
                        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                        c.setParameters(b);
                    } catch (Throwable ignored) {
                    }
                }
                int idx;
                try {
                    idx = c.dequeueOutputBuffer(info, 10000);
                } catch (Throwable t) {
                    break;
                }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    emitConfig(c.getOutputFormat());
                } else if (idx >= 0) {
                    ByteBuffer buf = c.getOutputBuffer(idx);
                    if (buf != null && info.size > 0) {
                        boolean isConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                        if (!isConfig) {
                            byte[] au = new byte[info.size];
                            buf.position(info.offset);
                            buf.get(au, 0, info.size);
                            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                            long pts = info.presentationTimeUs > 0
                                    ? info.presentationTimeUs
                                    : (System.nanoTime() / 1000L - startAt);
                            sink.onFrame(au, pts, key);
                        }
                    }
                    try {
                        c.releaseOutputBuffer(idx, false);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } finally {
            releaseAll();
        }
    }

    private void emitConfig(MediaFormat f) {
        try {
            int w = f.getInteger(MediaFormat.KEY_WIDTH);
            int h = f.getInteger(MediaFormat.KEY_HEIGHT);
            byte[] csd0 = null;
            byte[] csd1 = null;
            if (f.containsKey("csd-0")) {
                ByteBuffer b = f.getByteBuffer("csd-0");
                if (b != null) {
                    csd0 = new byte[b.remaining()];
                    b.get(csd0);
                }
            }
            if (f.containsKey("csd-1")) {
                ByteBuffer b = f.getByteBuffer("csd-1");
                if (b != null) {
                    csd1 = new byte[b.remaining()];
                    b.get(csd1);
                }
            }
            sink.onConfig(codecType, csd0, csd1, w, h);
        } catch (Throwable t) {
            sink.onLog("读取编码参数失败: " + t);
        }
    }

    /* ---------------- 虚拟屏（隐藏 API，全反射） ---------------- */

    private boolean createDisplay(Surface surface, int w, int h) {
        // Android 14 起 SurfaceControl.createDisplay 被移除了，改走 DisplayManager 的隐藏接口
        if (createViaDisplayManager(surface, w, h)) return true;
        if (createViaSurfaceControl(surface, w, h)) return true;
        sink.onLog("虚拟屏创建失败（本机系统接口与已知签名都不匹配）");
        return false;
    }

    /**
     * 主路径：DisplayManager.createVirtualDisplay(name, w, h, dpi, surface, flags, callback, handler)。
     * 隐藏 API，需要 CAPTURE_VIDEO_OUTPUT 级别的权限——root 进程可以过。
     * AUTO_MIRROR 让它跟随默认显示器；PUBLIC 让合成器把它当普通显示器。
     */
    private boolean createViaDisplayManager(Surface surface, int w, int h) {
        try {
            android.content.Context ctx = ActivityThreadHolder.context();
            if (ctx == null) {
                sink.onLog("拿不到系统 Context，虚拟屏不可用");
                return false;
            }
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(
                            android.content.Context.DISPLAY_SERVICE);
            if (dm == null) return false;

            int dpi = 160;
            try {
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                dm.getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(metrics);
                if (metrics.densityDpi > 0) dpi = metrics.densityDpi;
            } catch (Throwable ignored) {
            }

            int flags = 0x10 /* AUTO_MIRROR */ | 0x1 /* PUBLIC */;
            Class<?> vdCls = Class.forName("android.hardware.display.VirtualDisplay");
            Class<?> cbCls = Class.forName("android.hardware.display.VirtualDisplay$Callback");
            Object vd = null;
            try {
                java.lang.reflect.Method m = android.hardware.display.DisplayManager.class.getMethod(
                        "createVirtualDisplay", String.class, int.class, int.class, int.class,
                        Surface.class, int.class, cbCls, android.os.Handler.class);
                vd = m.invoke(dm, "vanta", w, h, dpi, surface, flags, null, null);
            } catch (NoSuchMethodException e1) {
                try {
                    java.lang.reflect.Method m = android.hardware.display.DisplayManager.class.getMethod(
                            "createVirtualDisplay", String.class, int.class, int.class, int.class,
                            Surface.class, int.class);
                    vd = m.invoke(dm, "vanta", w, h, dpi, surface, flags);
                } catch (NoSuchMethodException e2) {
                    java.lang.reflect.Method m = android.hardware.display.DisplayManager.class.getMethod(
                            "createVirtualDisplay", String.class, int.class, int.class, int.class, Surface.class);
                    vd = m.invoke(dm, "vanta", w, h, dpi, surface);
                }
            }
            if (vd == null) {
                sink.onLog("createVirtualDisplay 返回空");
                return false;
            }
            virtualDisplay = vd;
            sink.onLog("虚拟屏已就绪（DisplayManager " + w + "x" + h + " 镜像）");
            return true;
        } catch (Throwable t) {
            sink.onLog("DisplayManager 虚拟屏失败: " + t);
            return false;
        }
    }

    /** 老设备路径（Android 13 及以前）：SurfaceControl.createDisplay + Transaction。 */
    private boolean createViaSurfaceControl(Surface surface, int w, int h) {
        try {
            IBinder token = newDisplayToken();
            if (token == null) return false;
            attachDisplaySurface(token, surface, w, h);
            displayToken = token;
            sink.onLog("虚拟屏已就绪（SurfaceControl）");
            return true;
        } catch (Throwable t) {
            sink.onLog("SurfaceControl 虚拟屏不可用: " + t);
            return false;
        }
    }

    private IBinder newDisplayToken() throws Exception {
        Method m = SurfaceControl.class.getDeclaredMethod("createDisplay", String.class, boolean.class);
        m.setAccessible(true);
        Object o = m.invoke(null, "vanta", false);
        return o instanceof IBinder ? (IBinder) o : null;
    }

    private void attachDisplaySurface(IBinder token, Surface surface, int w, int h) {
        int sw = screenW > 0 ? screenW : w;
        int sh = screenH > 0 ? screenH : h;
        try {
            // Android 10+：SurfaceControl.Transaction
            Class<?> txnCls = Class.forName("android.view.SurfaceControl$Transaction");
            Object txn = txnCls.getConstructor().newInstance();
            callTxn(txnCls, txn, "setDisplaySurface", IBinder.class, Surface.class, token, surface);
            try {
                callTxn(txnCls, txn, "setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class,
                        token, 0, new Rect(0, 0, sw, sh), new Rect(0, 0, w, h));
            } catch (Throwable ignored) {
            }
            try {
                callTxn(txnCls, txn, "setDisplayLayerStack", IBinder.class, int.class, token, 0);
            } catch (Throwable ignored) {
            }
            try {
                callTxn(txnCls, txn, "setDisplayPowerMode", IBinder.class, int.class, token, 2 /* SCREEN_ON */);
            } catch (Throwable ignored) {
            }
            txnCls.getMethod("apply").invoke(txn);
            sink.onLog("虚拟屏投影 " + sw + "x" + sh + " -> " + w + "x" + h);
        } catch (Throwable e) {
            // 老版本：静态方法 + openTransaction。整段包在 try 里，失败就记日志放弃。
            try {
                Method open = SurfaceControl.class.getDeclaredMethod("openTransaction");
                open.setAccessible(true);
                open.invoke(null);
                try {
                    Method m = SurfaceControl.class.getDeclaredMethod("setDisplaySurface", IBinder.class, Surface.class);
                    m.setAccessible(true);
                    m.invoke(null, token, surface);
                    Method p = SurfaceControl.class.getDeclaredMethod("setDisplayProjection",
                            IBinder.class, int.class, Rect.class, Rect.class);
                    p.setAccessible(true);
                    p.invoke(null, token, 0, new Rect(0, 0, sw, sh), new Rect(0, 0, w, h));
                    Method ls = SurfaceControl.class.getDeclaredMethod("setDisplayLayerStack", IBinder.class, int.class);
                    ls.setAccessible(true);
                    ls.invoke(null, token, 0);
                } finally {
                    try {
                        Method close = SurfaceControl.class.getDeclaredMethod("closeTransaction");
                        close.setAccessible(true);
                        close.invoke(null);
                    } catch (Throwable ignored) {
                    }
                }
                sink.onLog("虚拟屏投影（旧接口）" + sw + "x" + sh + " -> " + w + "x" + h);
            } catch (Throwable e2) {
                sink.onLog("虚拟屏投影失败: " + e2);
            }
        }
    }

    private void callTxn(Class<?> txnCls, Object txn, String name,
                         Class<?> a1, Class<?> a2, Object v1, Object v2) throws Exception {
        Method m = txnCls.getMethod(name, a1, a2);
        m.invoke(txn, v1, v2);
    }

    private void callTxn(Class<?> txnCls, Object txn, String name, Class<?> a1, Class<?> a2,
                         Class<?> a3, Class<?> a4, Object v1, Object v2, Object v3, Object v4) throws Exception {
        Method m = txnCls.getMethod(name, a1, a2, a3, a4);
        m.invoke(txn, v1, v2, v3, v4);
    }

    private void releaseAll() {
        Object vd = virtualDisplay;
        virtualDisplay = null;
        if (vd != null) {
            try {
                vd.getClass().getMethod("release").invoke(vd);
            } catch (Throwable ignored) {
            }
        }
        IBinder token = displayToken;
        displayToken = null;
        if (token != null) {
            try {
                Method m = SurfaceControl.class.getDeclaredMethod("destroyDisplay", IBinder.class);
                m.setAccessible(true);
                m.invoke(null, token);
            } catch (Throwable ignored) {
            }
        }
        synchronized (codecLock) {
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
            Surface s = inputSurface;
            inputSurface = null;
            if (s != null) {
                try {
                    s.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 监视屏幕尺寸变化（旋转），尺寸一变就重建编码器。 */
    private void watch() {
        int lastW = 0;
        int lastH = 0;
        while (running) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            int[] size = screenSize();
            if (size[0] > 0 && size[1] > 0) {
                if (lastW == 0) {
                    lastW = size[0];
                    lastH = size[1];
                } else if (size[0] != lastW || size[1] != lastH) {
                    lastW = size[0];
                    lastH = size[1];
                    sink.onLog("屏幕尺寸变化 " + lastW + "x" + lastH + "，重建采集");
                    restartPending = true;
                }
            }
        }
    }

    private int[] screenSize() {
        try {
            android.content.Context ctx = ActivityThreadHolder.context();
            if (ctx == null) return new int[]{screenW, screenH};
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(
                            android.content.Context.DISPLAY_SERVICE);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            android.graphics.Point p = new android.graphics.Point();
            d.getRealSize(p);
            screenW = p.x;
            screenH = p.y;
            return new int[]{p.x, p.y};
        } catch (Throwable t) {
            return new int[]{screenW, screenH};
        }
    }
}
