package com.vanta.remote.test;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;
import com.vanta.remote.root.AudioEncoder;
import com.vanta.remote.root.FileOps;
import com.vanta.remote.root.ScreenEncoder;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

/**
 * 探针版「被控端」：用真实的 ScreenEncoder / AudioEncoder / FileOps 跑起来，
 * 但对控制端说的是正式 App 的业务协议。
 *
 * 用途：这台机器上 App 拿不到 su 时，没法走 App 自己的被控端；但 adb shell 是 root，
 * 可以用它把「虚拟屏采集 + H.265 编码 + AAC + 文件浏览」整条链路真跑一遍，
 * 再让手机上的控制端连进来，验证解码、播放、下载。
 *
 * 用法（设备上，root）：
 *   CLASSPATH=/data/local/tmp/vanta-probe.jar app_process /system/bin \
 *       com.vanta.remote.test.AgentHostSim 9100 [avc|hevc]
 */
public final class AgentHostSim {

    public static void main(String[] args) {
        final int port = args.length > 0 ? Integer.parseInt(args[0]) : 9100;
        final int codec0 = args.length > 1 && "hevc".equalsIgnoreCase(args[1])
                ? Proto.CODEC_HEVC : Proto.CODEC_AVC;
        com.vanta.remote.root.ActivityThreadHolder.prepareMainThread();
        com.vanta.remote.root.ActivityThreadHolder.warmUp();
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    new AgentHostSim().run(port, codec0);
                } catch (Throwable t) {
                    t.printStackTrace();
                } finally {
                    try {
                        android.os.Looper.getMainLooper().quit();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "sim");
        worker.setDaemon(true);
        worker.start();
        try {
            android.os.Looper.loop();
        } catch (Throwable ignored) {
        }
    }

    private Link link;
    private ScreenEncoder screen;
    private AudioEncoder audio;
    private volatile int codec;
    private volatile int bitrate = 8000000;
    private volatile long frameCount;
    private volatile long bytes;
    private volatile boolean alive = true;

    private void run(int port, int codec0) throws Exception {
        codec = codec0;
        ServerSocket ss = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"));
        System.out.println("[sim] 监听 " + port + "，编码 " + Proto.codecName(codec));
        Socket s = ss.accept();
        s.setTcpNoDelay(true);
        Link l = new Link(s);
        link = l;
        System.out.println("[sim] 控制端已接入");

        Link.Frame f = l.read();
        if (f.type != Proto.T_HELLO) {
            System.out.println("[sim] 首帧不是 HELLO: " + Proto.typeName(f.type));
            return;
        }
        Link.R r = new Link.R(f.data);
        int ver = r.i();
        String name = r.utf();
        String pin = r.utf();
        System.out.println("[sim] HELLO ver=" + ver + " name=" + name + " pin=" + pin);
        Link.W hello = new Link.W();
        hello.i(Proto.ST_OK).utf("AgentHostSim").i(35).i(0).i(0).i(0).utf("ok");
        l.send(Proto.T_HELLO_RESP, hello.toByteArray());

        startScreen(codec);

        while (alive) {
            try {
                Link.Frame fr = l.read();
                handle(fr);
            } catch (Throwable t) {
                System.out.println("[sim] 读循环结束: " + t);
                alive = false;
            }
        }
        stopAll();
    }

    private void startScreen(int c) {
        if (screen != null) {
            screen.stop();
            screen = null;
        }
        int w = 1080;
        int h = 1920;
        try {
            android.content.Context ctx = com.vanta.remote.root.ActivityThreadHolder.context();
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(
                            android.content.Context.DISPLAY_SERVICE);
            android.graphics.Point p = new android.graphics.Point();
            dm.getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealSize(p);
            if (p.x > 0 && p.y > 0) {
                w = p.x;
                h = p.y;
            }
        } catch (Throwable ignored) {
        }
        System.out.println("[sim] 屏幕 " + w + "x" + h);
        ScreenEncoder se = new ScreenEncoder(new ScreenEncoder.Sink() {
            @Override
            public void onConfig(int codec, byte[] csd0, byte[] csd1, int w, int h) {
                try {
                    System.out.println("[sim] 视频配置 " + Proto.codecName(codec) + " " + w + "x" + h
                            + " csd0=" + (csd0 == null ? 0 : csd0.length)
                            + " csd1=" + (csd1 == null ? 0 : csd1.length));
                    Link.W p = new Link.W();
                    p.i(codec).i(w).i(h).i(0).bytes(csd0).bytes(csd1);
                    link.send(Proto.T_VIDEO_CONFIG, p.toByteArray());
                } catch (Throwable t) {
                    System.out.println("[sim] 发配置失败: " + t);
                }
            }

            @Override
            public void onFrame(byte[] annexb, long ptsUs, boolean keyframe) {
                try {
                    Link.W p = new Link.W();
                    p.l(ptsUs).i(keyframe ? 1 : 0).bytes(annexb);
                    link.send(Proto.T_VIDEO_DATA, p.toByteArray());
                    frameCount++;
                    bytes += annexb.length;
                    if (frameCount <= 3 || frameCount % 90 == 0) {
                        System.out.println("[sim] 已发 " + frameCount + " 帧 / " + (bytes / 1024) + " KB"
                                + " key=" + keyframe + " size=" + annexb.length);
                    }
                } catch (Throwable t) {
                    System.out.println("[sim] 发帧失败: " + t);
                }
            }

            @Override
            public void onLog(String msg) {
                System.out.println("[enc] " + msg);
            }
        });
        se.setDisplaySize(w, h);
        se.start(c, bitrate, 1);
        screen = se;
    }

    private void startAudio() {
        if (audio != null) return;
        AudioEncoder ae = new AudioEncoder(new AudioEncoder.Sink() {
            @Override
            public void onConfig(int sampleRate, int channels, byte[] asc) {
                try {
                    System.out.println("[sim] 音频配置 " + sampleRate + "Hz " + channels + "ch asc="
                            + (asc == null ? 0 : asc.length));
                    Link.W p = new Link.W();
                    p.i(sampleRate).i(channels).bytes(asc);
                    link.send(Proto.T_AUDIO_CONFIG, p.toByteArray());
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onFrame(byte[] frame, long ptsUs) {
                try {
                    Link.W p = new Link.W();
                    p.l(ptsUs).bytes(frame);
                    link.send(Proto.T_AUDIO_DATA, p.toByteArray());
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onLog(String msg) {
                System.out.println("[aud] " + msg);
            }
        });
        ae.start(44100, 2);
        audio = ae;
    }

    private void handle(Link.Frame f) throws Exception {
        switch (f.type) {
            case Proto.T_QUALITY: {
                Link.R r = new Link.R(f.data);
                int br = r.i();
                int div = r.i();
                System.out.println("[sim] 画质 " + (br / 1000) + "kbps 1/" + div);
                if (screen != null) screen.setParams(br, div);
                break;
            }
            case Proto.T_REQ_KEY: {
                System.out.println("[sim] 请求关键帧");
                if (screen != null) screen.requestKeyFrame();
                break;
            }
            case Proto.T_CODEC_REQ: {
                int c = new Link.R(f.data).i();
                System.out.println("[sim] 切换编码 " + Proto.codecName(c));
                codec = c;
                startScreen(c);
                break;
            }
            case Proto.T_AUDIO_ON: {
                int on = new Link.R(f.data).i();
                System.out.println("[sim] 音频开关 " + on);
                if (on != 0) startAudio();
                else if (audio != null) {
                    audio.stop();
                    audio = null;
                }
                break;
            }
            case Proto.T_FILE_LIST_REQ: {
                String path = new Link.R(f.data).utf();
                List<FileOps.Entry> list = FileOps.list(path);
                System.out.println("[sim] 列目录 " + path + " -> " + list.size() + " 项");
                Link.W w = new Link.W();
                w.utf(path).i(list.size());
                for (FileOps.Entry e : list) w.utf(e.name).l(e.size).i(e.dir ? 1 : 0);
                link.send(Proto.T_FILE_LIST_RESP, w.toByteArray());
                break;
            }
            case Proto.T_FILE_PULL_REQ: {
                final String path = new Link.R(f.data).utf();
                System.out.println("[sim] 拉取 " + path);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        FileOps.read(path, new FileOps.ChunkSink() {
                            @Override
                            public void onBegin(String name, long size) throws Exception {
                                System.out.println("[sim] 开始发送 " + name + " " + size + "B");
                                Link.W w = new Link.W();
                                w.utf(name).l(size);
                                link.send(Proto.T_FILE_PULL_BEGIN, w.toByteArray());
                            }

                            @Override
                            public void onChunk(byte[] data, int len) throws Exception {
                                Link.W w = new Link.W();
                                w.raw(data, 0, len);
                                link.send(Proto.T_FILE_PULL_CHUNK, w.toByteArray());
                            }

                            @Override
                            public void onEnd() throws Exception {
                                link.send(Proto.T_FILE_PULL_END, new byte[0]);
                                System.out.println("[sim] 发送完成");
                            }

                            @Override
                            public void onError(String msg) {
                                System.out.println("[sim] 拉取失败: " + msg);
                                try {
                                    Link.W w = new Link.W();
                                    w.utf(msg);
                                    link.send(Proto.T_FILE_PULL_ERR, w.toByteArray());
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                    }
                }, "sim-pull").start();
                break;
            }
            case Proto.T_TOUCH: {
                // 只记日志，不注入（避免误动模拟器）
                Link.R r = new Link.R(f.data);
                int n = r.i();
                if (n > 0) {
                    int id = r.i();
                    float x = r.f();
                    float y = r.f();
                    System.out.println("[sim] 触摸 n=" + n + " (" + (int) x + "," + (int) y + ")");
                }
                break;
            }
            case Proto.T_BYE:
                System.out.println("[sim] 控制端断开");
                alive = false;
                break;
            case Proto.T_PING:
                link.send(Proto.T_PONG, new byte[0]);
                break;
            default:
                break;
        }
    }

    private void stopAll() {
        alive = false;
        if (screen != null) {
            screen.stop();
            screen = null;
        }
        if (audio != null) {
            audio.stop();
            audio = null;
        }
    }
}
