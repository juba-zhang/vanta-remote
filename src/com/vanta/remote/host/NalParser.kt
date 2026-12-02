package com.vanta.remote.host

import java.io.ByteArrayOutputStream

/**
 * 把 screenrecord 输出的 Annex-B 裸流切成「访问单元(Access Unit)」下发。
 *
 * 访问单元保持 Annex-B 起始码格式：实测 MediaCodec 的 AVC 解码器（OMX / C2 软解）对
 * 长度前缀格式会静默不出帧，对 Annex-B 才正常解码。SPS/PPS 单独抽出来作为 csd 同时下发。
 */
class NalParser(private val sink: Sink) {

    interface Sink {
        fun onConfig(sps: ByteArray, pps: ByteArray, width: Int, height: Int)

        fun onAccessUnit(avcc: ByteArray, keyframe: Boolean)

        fun onLog(msg: String)
    }

    private var buf: ByteArray = ByteArray(256 * 1024)
    private var len: Int = 0

    private val au: ByteArrayOutputStream = ByteArrayOutputStream(128 * 1024)
    private var auHasVcl: Boolean = false
    private var auHasKey: Boolean = false
    private var auNals: Int = 0

    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var configSent: Boolean = false
    private var lastW: Int = -1
    private var lastH: Int = -1

    @Synchronized
    fun feed(data: ByteArray, n: Int) {
        if (len + n > buf.size) {
            var need = Math.max(buf.size * 2, len + n)
            if (need > MAX_BUF) {
                sink.onLog("NAL 缓冲超限，重置")
                len = 0
                resetAu()
                need = MAX_BUF
                if (n > need) return
            }
            val nb = ByteArray(need)
            System.arraycopy(buf, 0, nb, 0, len)
            buf = nb
        }
        System.arraycopy(data, 0, buf, len, n)
        len += n
        parse()
    }

    @Synchronized
    fun reset() {
        len = 0
        resetAu()
        sps = null
        pps = null
        configSent = false
    }

    private fun resetAu() {
        au.reset()
        auHasVcl = false
        auHasKey = false
        auNals = 0
    }

    private fun parse() {
        var pos = 0
        while (true) {
            val sc = findStartCode(pos)
            if (sc < 0) break
            val nalStart = sc + 3
            val next = findStartCode(nalStart)
            if (next < 0) {
                pos = sc // 这个 NAL 还没收全，留到下一轮
                break
            }
            var nalEnd = next
            // 4 字节起始码 00 00 00 01 会在 next 前多一个 0，属于下一个起始码
            while (nalEnd > nalStart && buf[nalEnd - 1] == 0.toByte()) nalEnd--
            if (nalEnd > nalStart) emitNal(nalStart, nalEnd - nalStart)
            pos = next
        }
        if (pos > 0) {
            val rest = len - pos
            if (rest > 0) System.arraycopy(buf, pos, buf, 0, rest)
            len = rest
        }
    }

    private fun findStartCode(from: Int): Int {
        for (i in from until len - 2) {
            if (buf[i] == 0.toByte() && buf[i + 1] == 0.toByte() && buf[i + 2] == 1.toByte()) return i
        }
        return -1
    }

    private fun emitNal(off: Int, n: Int) {
        val type = buf[off].toInt() and 0x1F
        if (type == 7) { // SPS
            sps = copy(off, n)
            maybeConfig()
            return
        }
        if (type == 8) { // PPS
            pps = copy(off, n)
            maybeConfig()
            return
        }
        val vcl = type >= 1 && type <= 5
        if (vcl && auHasVcl) flushAu()
        // 以 Annex-B 起始码 + NAL 组成访问单元。
        // 实测（emu + 真机）MediaCodec 的 AVC 解码器对长度前缀(AVCC)会静默丢帧，
        // 对 Annex-B 才稳定出画面，所以线路层直接用 Annex-B。
        au.write(0)
        au.write(0)
        au.write(0)
        au.write(1)
        au.write(buf, off, n)
        auNals++
        if (vcl) {
            auHasVcl = true
            if (type == 5) auHasKey = true
        }
    }

    private fun maybeConfig() {
        val s = sps ?: return
        val p = pps ?: return
        val size = SpsParser.parse(s)
        val w = size?.width ?: -1
        val h = size?.height ?: -1
        val changed = !configSent || w != lastW || h != lastH
        if (!changed) return
        lastW = w
        lastH = h
        configSent = true
        sink.onConfig(s, p, w, h)
    }

    private fun flushAu() {
        if (auNals == 0) {
            resetAu()
            return
        }
        val data = au.toByteArray()
        val key = auHasKey
        resetAu()
        sink.onAccessUnit(data, key)
    }

    private fun copy(off: Int, n: Int): ByteArray {
        val a = ByteArray(n)
        System.arraycopy(buf, off, a, 0, n)
        return a
    }

    private companion object {
        private const val MAX_BUF = 8 * 1024 * 1024
    }
}
