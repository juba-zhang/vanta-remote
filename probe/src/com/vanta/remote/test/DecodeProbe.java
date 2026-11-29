package com.vanta.remote.test;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;

import com.vanta.remote.host.NalParser;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 解码策略探针：用同一段真实 screenrecord 码流，测试几种 MediaCodec 喂法哪种能出帧。
 *
 * 用法（root）：app_process /system/bin com.vanta.remote.test.DecodeProbe [h264文件]
 */
public final class DecodeProbe {

    private static byte[] sps;
    private static byte[] pps;
    private static int width;
    private static int height;
    private static final List<byte[]> aus = new ArrayList<byte[]>();
    private static final List<Boolean> keys = new ArrayList<Boolean>();

    public static void main(String[] args) {
        try {
            // SurfaceTexture 需要 Looper
            android.os.Looper.prepare();
            String file = args.length > 0 ? args[0] : "/data/local/tmp/probe.h264";
            load(file);
            System.out.println("[probe] sps=" + sps.length + "B pps=" + pps.length + "B "
                    + width + "x" + height + " aus=" + aus.size());
            // 逐个点名试所有 AVC 解码器
            for (android.media.MediaCodecInfo ci : new android.media.MediaCodecList(
                    android.media.MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (ci.isEncoder()) continue;
                boolean avc = false;
                for (String t : ci.getSupportedTypes()) {
                    if ("video/avc".equals(t)) avc = true;
                }
                if (!avc) continue;
                tryByName(ci.getName());
                tryByNameAnnexB(ci.getName());
            }
            System.out.println("[probe] done");
            System.exit(0);
        } catch (Throwable t) {
            System.out.println("[probe] FATAL " + t);
            t.printStackTrace(System.out);
        }
    }

    private static void load(String path) throws Exception {
        final byte[] spsHolderTmp[] = new byte[1][];
        final byte[] ppsHolderTmp = new byte[1];
        final byte[][] spsH = new byte[1][];
        final byte[][] ppsH = new byte[1][];
        final int[] wh = new int[2];
        NalParser p = new NalParser(new NalParser.Sink() {
            @Override
            public void onConfig(byte[] s, byte[] pp, int w, int h) {
                spsH[0] = s;
                ppsH[0] = pp;
                wh[0] = w;
                wh[1] = h;
            }

            @Override
            public void onAccessUnit(byte[] avcc, boolean keyframe) {
                if (aus.size() < 400) {
                    aus.add(avcc);
                    keys.add(keyframe);
                }
            }

            @Override
            public void onLog(String msg) {
            }
        });
        File f = new File(path);
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) p.feed(buf, n);
        in.close();
        sps = spsH[0];
        pps = ppsH[0];
        width = wh[0];
        height = wh[1];
    }

    /** AVCC 的 AU 转回 Annex-B（每个 NAL 前加 00 00 00 01）。 */
    private static byte[] avccToAnnexB(byte[] avcc) {
        int off = 0;
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(avcc.length + 16);
        while (off + 4 <= avcc.length) {
            int len = ((avcc[off] & 0xFF) << 24) | ((avcc[off + 1] & 0xFF) << 16)
                    | ((avcc[off + 2] & 0xFF) << 8) | (avcc[off + 3] & 0xFF);
            off += 4;
            if (len <= 0 || off + len > avcc.length) break;
            bo.write(0); bo.write(0); bo.write(0); bo.write(1);
            bo.write(avcc, off, len);
            off += len;
        }
        return bo.toByteArray();
    }

    private static void tryByNameAnnexB(String codecName) {
        MediaCodec codec = null;
        SurfaceTexture st = null;
        Surface surface = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(width, height);
            surface = new Surface(st);
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
            format.setByteBuffer("csd-0", withStartCode(sps));
            format.setByteBuffer("csd-1", withStartCode(pps));
            codec = MediaCodec.createByCodecName(codecName);
            codec.configure(format, surface, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int fed = 0, out = 0;
            for (int i = 0; i < aus.size() && fed < 40; i++) {
                byte[] au = avccToAnnexB(aus.get(i));
                int idx = codec.dequeueInputBuffer(10000);
                if (idx >= 0) {
                    ByteBuffer bb = codec.getInputBuffer(idx);
                    bb.clear();
                    bb.put(au, 0, Math.min(au.length, bb.capacity()));
                    codec.queueInputBuffer(idx, 0, Math.min(au.length, bb.capacity()), i * 16666L, 0);
                    fed++;
                }
                long dl = System.currentTimeMillis() + 12;
                while (System.currentTimeMillis() < dl) {
                    int o = codec.dequeueOutputBuffer(info, 2);
                    if (o >= 0) {
                        codec.releaseOutputBuffer(o, false);
                        out++;
                    } else {
                        break;
                    }
                }
            }
            long dl = System.currentTimeMillis() + 1500;
            while (System.currentTimeMillis() < dl && out < 5) {
                int o = codec.dequeueOutputBuffer(info, 50);
                if (o >= 0) {
                    codec.releaseOutputBuffer(o, false);
                    out++;
                }
            }
            System.out.println("[probe] " + codecName + " [AnnexB] -> fed=" + fed + " output=" + out
                    + (out > 0 ? "  OK" : "  NO-OUTPUT"));
        } catch (Throwable t) {
            System.out.println("[probe] " + codecName + " [AnnexB] -> EXCEPTION " + t);
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) { }
                try { codec.release(); } catch (Throwable ignored) { }
            }
            if (surface != null) try { surface.release(); } catch (Throwable ignored) { }
            if (st != null) try { st.release(); } catch (Throwable ignored) { }
        }
    }

    private static void tryByName(String codecName) {
        MediaCodec codec = null;
        SurfaceTexture st = null;
        Surface surface = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(width, height);
            surface = new Surface(st);
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
            format.setByteBuffer("csd-0", withStartCode(sps));
            format.setByteBuffer("csd-1", withStartCode(pps));
            codec = MediaCodec.createByCodecName(codecName);
            codec.configure(format, surface, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int fed = 0, out = 0;
            for (int i = 0; i < aus.size() && fed < 40; i++) {
                int idx = codec.dequeueInputBuffer(10000);
                if (idx >= 0) {
                    byte[] au = aus.get(i);
                    ByteBuffer bb = codec.getInputBuffer(idx);
                    bb.clear();
                    bb.put(au, 0, Math.min(au.length, bb.capacity()));
                    codec.queueInputBuffer(idx, 0, Math.min(au.length, bb.capacity()), i * 16666L, 0);
                    fed++;
                }
                long dl = System.currentTimeMillis() + 12;
                while (System.currentTimeMillis() < dl) {
                    int o = codec.dequeueOutputBuffer(info, 2);
                    if (o >= 0) {
                        codec.releaseOutputBuffer(o, false);
                        out++;
                    } else {
                        break;
                    }
                }
            }
            long dl = System.currentTimeMillis() + 1500;
            while (System.currentTimeMillis() < dl && out < 5) {
                int o = codec.dequeueOutputBuffer(info, 50);
                if (o >= 0) {
                    codec.releaseOutputBuffer(o, false);
                    out++;
                }
            }
            System.out.println("[probe] " + codecName + " -> fed=" + fed + " output=" + out
                    + (out > 0 ? "  OK" : "  NO-OUTPUT"));
        } catch (Throwable t) {
            System.out.println("[probe] " + codecName + " -> EXCEPTION " + t);
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) { }
                try { codec.release(); } catch (Throwable ignored) { }
            }
            if (surface != null) try { surface.release(); } catch (Throwable ignored) { }
            if (st != null) try { st.release(); } catch (Throwable ignored) { }
        }
    }

    private static boolean tryStrategy(String name, boolean useCsd, boolean maxInput, boolean inband) {
        MediaCodec codec = null;
        Surface surface = null;
        SurfaceTexture st = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(width, height);
            surface = new Surface(st);

            MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
            if (useCsd) {
                format.setByteBuffer("csd-0", withStartCode(sps));
                format.setByteBuffer("csd-1", withStartCode(pps));
            }
            if (maxInput) {
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024);
            }
            codec = MediaCodec.createDecoderByType("video/avc");
            codec.configure(format, surface, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int fed = 0;
            int out = 0;
            int fedIdr = 0;
            for (int i = 0; i < aus.size() && fed < 60; i++) {
                byte[] au = aus.get(i);
                boolean key = keys.get(i);
                if (inband && key) {
                    au = concat(new byte[][]{annexB(sps), annexB(pps), au});
                    fedIdr++;
                }
                int idx = codec.dequeueInputBuffer(10000);
                if (idx >= 0) {
                    ByteBuffer bb = codec.getInputBuffer(idx);
                    bb.clear();
                    bb.put(au);
                    codec.queueInputBuffer(idx, 0, au.length, i * 16666L, 0);
                    fed++;
                }
                long deadline = System.currentTimeMillis() + 12;
                while (System.currentTimeMillis() < deadline) {
                    int o = codec.dequeueOutputBuffer(info, 2);
                    if (o >= 0) {
                        codec.releaseOutputBuffer(o, false);
                        out++;
                    } else {
                        break;
                    }
                }
            }
            // 排空
            long deadline = System.currentTimeMillis() + 1500;
            while (System.currentTimeMillis() < deadline && out < 5) {
                int o = codec.dequeueOutputBuffer(info, 50);
                if (o >= 0) {
                    codec.releaseOutputBuffer(o, false);
                    out++;
                }
            }
            System.out.println("[probe] " + name + " -> fed=" + fed + " idr=" + fedIdr + " output=" + out
                    + (out > 0 ? "  OK" : "  NO-OUTPUT"));
            return out > 0;
        } catch (Throwable t) {
            System.out.println("[probe] " + name + " -> EXCEPTION " + t);
            return false;
        } finally {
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
            if (surface != null) surface.release();
            if (st != null) st.release();
        }
    }

    private static ByteBuffer withStartCode(byte[] nal) {
        ByteBuffer b = ByteBuffer.allocateDirect(nal.length + 4);
        b.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 1).put(nal);
        b.flip();
        return b;
    }

    private static byte[] annexB(byte[] nal) {
        byte[] r = new byte[nal.length + 4];
        r[3] = 1;
        System.arraycopy(nal, 0, r, 4, nal.length);
        return r;
    }

    private static byte[] concat(byte[][] parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int off = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, r, off, p.length);
            off += p.length;
        }
        return r;
    }
}
