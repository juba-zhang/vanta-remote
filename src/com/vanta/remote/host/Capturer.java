package com.vanta.remote.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * 被控端抓屏：用系统自带 screenrecord 把 H.264 直接吐到 stdout，走硬件编码，几乎不占 CPU。
 *
 * 注意：
 *  - screenrecord 单次最长 180 秒（非 debuggable 固件），这里到点自动重启；
 *  - 旋转屏幕时编码器会重启，输出里出现新的 SPS，NalParser 会自动发新的 VIDEO_CONFIG；
 *  - stderr 必须与 stdout 分开，否则错误信息会污染码流；
 *  - 码率/分辨率可在会话中被控制端改（setParams），通过重启编码进程生效。
 */
public final class Capturer {

    public interface Exec {
        Process run(String shellCmd) throws IOException;
    }

    public interface Sink {
        void onConfig(byte[] sps, byte[] pps, int width, int height);

        void onAccessUnit(byte[] avcc, boolean keyframe);

        void onLog(String msg);
    }

    private final Exec exec;
    private final Sink sink;

    private volatile int bitrate;
    private volatile int divisor = 1;
    private volatile int displayW;
    private volatile int displayH;

    private volatile boolean running;
    private volatile Process proc;
    private Thread thread;
    private int failures;

    /** 本次中断是我们为了要关键帧 / 改参数而主动触发的，不算失败 */
    private volatile boolean killRequested;

    public Capturer(Exec exec, int bitrate, Sink sink) {
        this.exec = exec;
        this.bitrate = bitrate <= 0 ? 8000000 : bitrate;
        this.sink = sink;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "fy-capture");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        killProc();
        if (thread != null) thread.interrupt();
        thread = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int bitrate() {
        return bitrate;
    }

    public int divisor() {
        return divisor;
    }

    /** 屏幕原始分辨率，用于换算实际抓屏尺寸。 */
    public void setDisplaySize(int w, int h) {
        if (w > 0 && h > 0) {
            displayW = w;
            displayH = h;
        }
    }

    /** 会话中调整画质：bitrate 生效；divisor 为整数分频（屏幕宽高都要能被整除）。 */
    public synchronized void setParams(int newBitrate, int newDivisor) {
        boolean changed = (newBitrate > 0 && newBitrate != bitrate)
                || (newDivisor > 0 && newDivisor != divisor);
        if (newBitrate > 0) bitrate = newBitrate;
        if (newDivisor > 0) divisor = newDivisor;
        if (!changed) return;
        int[] size = actualSize();
        sink.onLog("画质切换: " + (bitrate / 1000) + " kbps, 分频 1/" + divisor
                + (divisor > 1 && size == null ? "（该分频不可用，回退原生分辨率）" : ""));
        restart();
    }

    /** 让被控端立刻产生新的关键帧（新的 SPS + IDR）：重启编码进程。 */
    public void requestKeyframe() {
        restart();
    }

    private void restart() {
        killRequested = true;
        killProc();
    }

    private void killProc() {
        Process p = proc;
        if (p != null) {
            try {
                p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 依据分频算出 --size 参数；不能整除（screenrecord 会判定宽高比不符）时返回 null。 */
    private int[] actualSize() {
        int d = divisor;
        int w = displayW;
        int h = displayH;
        if (d <= 1 || w <= 0 || h <= 0) return null;
        if (w % d != 0 || h % d != 0) return null;
        int sw = w / d;
        int sh = h / d;
        if (sw < 240 || sh < 240) return null;
        return new int[]{sw, sh};
    }

    private String buildCommand() {
        StringBuilder sb = new StringBuilder("screenrecord --output-format=h264");
        sb.append(" --bit-rate ").append(bitrate);
        sb.append(" --time-limit 180");
        int[] size = actualSize();
        if (size != null) {
            sb.append(" --size ").append(size[0]).append('x').append(size[1]);
        }
        sb.append(" -");
        return sb.toString();
    }

    private void loop() {
        sink.onLog("抓屏启动 (" + (bitrate / 1000) + " kbps, 分频 1/" + divisor + ")");
        while (running) {
            boolean ok = false;
            try {
                captureOnce();
                ok = true;
            } catch (Throwable t) {
                if (killRequested) {
                    ok = true; // 主动重启编码，属正常流程
                } else if (running && failures < 3) {
                    sink.onLog("抓屏中断: " + t);
                }
            }
            killRequested = false;
            if (!running) break;
            if (ok) {
                failures = 0;
            } else {
                failures++;
                if (failures == 5) {
                    sink.onLog("无法启动 screenrecord：被控端未获得 root 或未授权，请重新连接并在手机上允许 root 请求");
                }
            }
            // 失败退避，最多 8 秒重试一次，避免刷屏和空转
            long sleep = failures == 0 ? 400L : Math.min(8000L, 500L * (1L << Math.min(failures, 4)));
            try {
                Thread.sleep(sleep);
            } catch (InterruptedException e) {
                break;
            }
        }
        sink.onLog("抓屏已停止");
    }

    private void captureOnce() throws IOException {
        String cmd = buildCommand();
        Process p = exec.run(cmd);
        proc = p;
        drainErr(p);
        InputStream is = p.getInputStream();
        final NalParser parser = new NalParser(new NalParser.Sink() {
            @Override
            public void onConfig(byte[] sps, byte[] pps, int width, int height) {
                sink.onConfig(sps, pps, width, height);
            }

            @Override
            public void onAccessUnit(byte[] avcc, boolean keyframe) {
                sink.onAccessUnit(avcc, keyframe);
            }

            @Override
            public void onLog(String msg) {
                sink.onLog(msg);
            }
        });
        byte[] b = new byte[64 * 1024];
        int n;
        try {
            while (running && (n = is.read(b)) > 0) {
                parser.feed(b, n);
            }
        } finally {
            try {
                p.destroy();
            } catch (Throwable ignored) {
            }
            proc = null;
        }
    }

    private void drainErr(final Process p) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                BufferedReader r = null;
                try {
                    r = new BufferedReader(new InputStreamReader(p.getErrorStream(), "UTF-8"));
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.length() > 0 && !line.startsWith("WARNING")) sink.onLog("screenrecord: " + line);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "fy-capture-err");
        t.setDaemon(true);
        t.start();
    }
}
