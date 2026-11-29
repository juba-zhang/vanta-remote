package com.vanta.remote.host;

import java.io.ByteArrayOutputStream;

/**
 * 把 screenrecord 输出的 Annex-B 裸流切成「访问单元(Access Unit)」下发。
 *
 * 访问单元保持 Annex-B 起始码格式：实测 MediaCodec 的 AVC 解码器（OMX / C2 软解）对
 * 长度前缀格式会静默不出帧，对 Annex-B 才正常解码。SPS/PPS 单独抽出来作为 csd 同时下发。
 */
public final class NalParser {

    public interface Sink {
        void onConfig(byte[] sps, byte[] pps, int width, int height);

        void onAccessUnit(byte[] avcc, boolean keyframe);

        void onLog(String msg);
    }

    private static final int MAX_BUF = 8 * 1024 * 1024;

    private final Sink sink;
    private byte[] buf = new byte[256 * 1024];
    private int len;

    private final ByteArrayOutputStream au = new ByteArrayOutputStream(128 * 1024);
    private boolean auHasVcl;
    private boolean auHasKey;
    private int auNals;

    private byte[] sps;
    private byte[] pps;
    private boolean configSent;
    private int lastW = -1;
    private int lastH = -1;

    public NalParser(Sink sink) {
        this.sink = sink;
    }

    public synchronized void feed(byte[] data, int n) {
        if (len + n > buf.length) {
            int need = Math.max(buf.length * 2, len + n);
            if (need > MAX_BUF) {
                sink.onLog("NAL 缓冲超限，重置");
                len = 0;
                resetAu();
                need = MAX_BUF;
                if (n > need) return;
            }
            byte[] nb = new byte[need];
            System.arraycopy(buf, 0, nb, 0, len);
            buf = nb;
        }
        System.arraycopy(data, 0, buf, len, n);
        len += n;
        parse();
    }

    public synchronized void reset() {
        len = 0;
        resetAu();
        sps = null;
        pps = null;
        configSent = false;
    }

    private void resetAu() {
        au.reset();
        auHasVcl = false;
        auHasKey = false;
        auNals = 0;
    }

    private void parse() {
        int pos = 0;
        while (true) {
            int sc = findStartCode(pos);
            if (sc < 0) break;
            int nalStart = sc + 3;
            int next = findStartCode(nalStart);
            if (next < 0) {
                pos = sc; // 这个 NAL 还没收全，留到下一轮
                break;
            }
            int nalEnd = next;
            // 4 字节起始码 00 00 00 01 会在 next 前多一个 0，属于下一个起始码
            while (nalEnd > nalStart && buf[nalEnd - 1] == 0) nalEnd--;
            if (nalEnd > nalStart) emitNal(nalStart, nalEnd - nalStart);
            pos = next;
        }
        if (pos > 0) {
            int rest = len - pos;
            if (rest > 0) System.arraycopy(buf, pos, buf, 0, rest);
            len = rest;
        }
    }

    private int findStartCode(int from) {
        for (int i = from; i + 2 < len; i++) {
            if (buf[i] == 0 && buf[i + 1] == 0 && buf[i + 2] == 1) return i;
        }
        return -1;
    }

    private void emitNal(int off, int n) {
        int type = buf[off] & 0x1F;
        if (type == 7) { // SPS
            sps = copy(off, n);
            maybeConfig();
            return;
        }
        if (type == 8) { // PPS
            pps = copy(off, n);
            maybeConfig();
            return;
        }
        boolean vcl = type >= 1 && type <= 5;
        if (vcl && auHasVcl) flushAu();
        // 以 Annex-B 起始码 + NAL 组成访问单元。
        // 实测（emu + 真机）MediaCodec 的 AVC 解码器对长度前缀(AVCC)会静默丢帧，
        // 对 Annex-B 才稳定出画面，所以线路层直接用 Annex-B。
        au.write(0);
        au.write(0);
        au.write(0);
        au.write(1);
        au.write(buf, off, n);
        auNals++;
        if (vcl) {
            auHasVcl = true;
            if (type == 5) auHasKey = true;
        }
    }

    private void maybeConfig() {
        if (sps == null || pps == null) return;
        SpsParser.Size size = SpsParser.parse(sps);
        int w = size == null ? -1 : size.width;
        int h = size == null ? -1 : size.height;
        boolean changed = !configSent || w != lastW || h != lastH;
        if (!changed) return;
        lastW = w;
        lastH = h;
        configSent = true;
        sink.onConfig(sps, pps, w, h);
    }

    private void flushAu() {
        if (auNals == 0) {
            resetAu();
            return;
        }
        byte[] data = au.toByteArray();
        boolean key = auHasKey;
        resetAu();
        sink.onAccessUnit(data, key);
    }

    private byte[] copy(int off, int n) {
        byte[] a = new byte[n];
        System.arraycopy(buf, off, a, 0, n);
        return a;
    }
}
