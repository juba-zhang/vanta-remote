package com.vanta.remote.test;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 编解码闭环探针：用设备自带的编码器产出 H.264，再用设备自带的解码器解回，
 * 用来判断「解码器是否真的工作」还是模拟器壳子。
 *
 * 用法：app_process /system/bin com.vanta.remote.test.EncodeDecodeProbe
 */
public final class EncodeDecodeProbe {

    private static final int W = 320;
    private static final int H = 240;
    private static final int FRAMES = 20;

    public static void main(String[] args) {
        try {
            android.os.Looper.prepare();
            System.out.println("[probe] encoders/decoders for video/avc:");
            for (MediaCodecInfo ci : new android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).getCodecInfos()) {
                for (String t : ci.getSupportedTypes()) {
                    if ("video/avc".equals(t)) {
                        System.out.println("[probe]   " + (ci.isEncoder() ? "ENC " : "DEC ") + ci.getName());
                    }
                }
            }
            run();
        } catch (Throwable t) {
            System.out.println("[probe] FATAL " + t);
            t.printStackTrace(System.out);
        }
    }

    private static void run() throws Exception {
        int colorFormat = pickColorFormat();
        System.out.println("[probe] encoder colorFormat=0x" + Integer.toHexString(colorFormat));

        MediaFormat ef = MediaFormat.createVideoFormat("video/avc", W, H);
        ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat);
        ef.setInteger(MediaFormat.KEY_BIT_RATE, 500000);
        ef.setInteger(MediaFormat.KEY_FRAME_RATE, 20);
        ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

        MediaCodec enc = MediaCodec.createEncoderByType("video/avc");
        enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();

        List<byte[]> frames = new ArrayList<byte[]>();
        List<Long> ptsList = new ArrayList<Long>();
        byte[] sps = null;
        byte[] pps = null;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        int ySize = W * H;
        int uvSize = ySize / 2;

        for (int i = 0; i < FRAMES + 6; i++) {
            if (i < FRAMES) {
                int idx = enc.dequeueInputBuffer(10000);
                if (idx >= 0) {
                    ByteBuffer bb = enc.getInputBuffer(idx);
                    bb.clear();
                    byte[] yuv = makeNv12(i);
                    bb.put(yuv, 0, Math.min(yuv.length, bb.capacity()));
                    enc.queueInputBuffer(idx, 0, Math.min(yuv.length, bb.capacity()),
                            i * 50000L, 0);
                }
            } else {
                int idx = enc.dequeueInputBuffer(10000);
                if (idx >= 0) {
                    enc.queueInputBuffer(idx, 0, 0, i * 50000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                }
            }
            long deadline = System.currentTimeMillis() + 30;
            while (System.currentTimeMillis() < deadline) {
                int o = enc.dequeueOutputBuffer(info, 2);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = enc.getOutputFormat();
                    if (of.containsKey("csd-0") && of.containsKey("csd-1")) {
                        sps = toBytes(of.getByteBuffer("csd-0"));
                        pps = toBytes(of.getByteBuffer("csd-1"));
                        System.out.println("[probe] encoder csd: sps=" + sps.length + "B pps=" + pps.length + "B"
                                + " spsHead=" + hex(sps, 6));
                    }
                } else if (o >= 0) {
                    ByteBuffer ob = enc.getOutputBuffer(o);
                    if (ob != null && info.size > 0) {
                        byte[] d = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(d);
                        frames.add(d);
                        ptsList.add(info.presentationTimeUs);
                    }
                    enc.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else {
                    break;
                }
            }
        }
        enc.stop();
        enc.release();

        System.out.println("[probe] encoded frames=" + frames.size()
                + " first=" + (frames.isEmpty() ? 0 : frames.get(0).length) + "B"
                + " head=" + (frames.isEmpty() ? "" : hex(frames.get(0), 8)));
        if (frames.isEmpty()) {
            System.out.println("[probe] RESULT: 编码器没有输出，无法测试解码器");
            return;
        }

        // ---- 解码（带 csd） ----
        int out1 = decode(frames, ptsList, sps, pps, true);
        System.out.println("[probe] decode WITH csd -> output=" + out1);
        // ---- 解码（不带 csd，靠码流内嵌 SPS/PPS） ----
        int out2 = decode(frames, ptsList, sps, pps, false);
        System.out.println("[probe] decode WITHOUT csd -> output=" + out2);
        System.out.println("[probe] RESULT decodedWithCsd=" + (out1 > 0) + " decodedWithoutCsd=" + (out2 > 0));
    }

    private static int decode(List<byte[]> frames, List<Long> pts, byte[] sps, byte[] pps, boolean useCsd)
            throws Exception {
        MediaFormat df = MediaFormat.createVideoFormat("video/avc", W, H);
        if (useCsd && sps != null && pps != null) {
            df.setByteBuffer("csd-0", ByteBuffer.wrap(sps));
            df.setByteBuffer("csd-1", ByteBuffer.wrap(pps));
        }
        MediaCodec dec = MediaCodec.createDecoderByType("video/avc");
        dec.configure(df, null, null, 0);
        dec.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int out = 0;
        int fed = 0;
        for (int i = 0; i < frames.size(); i++) {
            int idx = dec.dequeueInputBuffer(10000);
            if (idx >= 0) {
                ByteBuffer bb = dec.getInputBuffer(idx);
                bb.clear();
                byte[] d = frames.get(i);
                bb.put(d, 0, Math.min(d.length, bb.capacity()));
                dec.queueInputBuffer(idx, 0, Math.min(d.length, bb.capacity()), pts.get(i), 0);
                fed++;
            }
            long deadline = System.currentTimeMillis() + 20;
            while (System.currentTimeMillis() < deadline) {
                int o = dec.dequeueOutputBuffer(info, 2);
                if (o >= 0) {
                    dec.releaseOutputBuffer(o, false);
                    out++;
                } else {
                    break;
                }
            }
        }
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline && out < 5) {
            int o = dec.dequeueOutputBuffer(info, 50);
            if (o >= 0) {
                dec.releaseOutputBuffer(o, false);
                out++;
            }
        }
        dec.stop();
        dec.release();
        System.out.println("[probe]   (fed=" + fed + ")");
        return out;
    }

    private static int pickColorFormat() {
        try {
            MediaCodecInfo[] infos = new android.media.MediaCodecList(
                    android.media.MediaCodecList.ALL_CODECS).getCodecInfos();
            for (MediaCodecInfo ci : infos) {
                if (!ci.isEncoder()) continue;
                for (String t : ci.getSupportedTypes()) {
                    if (!"video/avc".equals(t)) continue;
                    int[] colors = ci.getCapabilitiesForType(t).colorFormats;
                    for (int c : colors) {
                        if (c == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) return c;
                    }
                    for (int c : colors) {
                        if (c == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) return c;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;
    }

    private static byte[] makeNv12(int frame) {
        int ySize = W * H;
        byte[] d = new byte[ySize + ySize / 2];
        int shift = (frame * 13) % W;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int v = ((x + shift) % 64 < 32) ? 60 : 200;
                d[y * W + x] = (byte) v;
            }
        }
        for (int i = ySize; i < d.length; i++) d[i] = (byte) 128;
        return d;
    }

    private static byte[] toBytes(ByteBuffer b) {
        if (b == null) return new byte[0];
        ByteBuffer d = b.duplicate();
        d.position(0);
        byte[] out = new byte[d.remaining()];
        d.get(out);
        return out;
    }

    private static String hex(byte[] d, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, d.length); i++) sb.append(String.format("%02x", d[i]));
        return sb.toString();
    }
}
