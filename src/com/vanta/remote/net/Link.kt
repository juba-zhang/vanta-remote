package com.vanta.remote.net

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.charset.Charset
import javax.net.ssl.SSLSocket

/** 一条帧流的读写端点。写操作带锁，可被视频线程与输入线程共用。 */
class Link @Throws(IOException::class) constructor(socket: Socket) {

    companion object {
        @JvmField
        val UTF8: Charset = Charset.forName("UTF-8")
    }

    class Frame(@JvmField val type: Int, @JvmField val data: ByteArray)

    private val sock: Socket = socket
    private val input: DataInputStream
    private val output: DataOutputStream
    private val writeLock = Any()

    init {
        sock.setTcpNoDelay(true)
        try {
            sock.sendBufferSize = 512 * 1024
            sock.receiveBufferSize = 512 * 1024
        } catch (_: Exception) {
        }
        input = DataInputStream(BufferedInputStream(sock.getInputStream(), 256 * 1024))
        output = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 256 * 1024))
    }

    fun socket(): Socket {
        return sock
    }

    @Throws(IOException::class)
    fun send(type: Int, payload: ByteArray?) {
        send(type, payload, 0, if (payload == null) 0 else payload.size)
    }

    @Throws(IOException::class)
    fun send(type: Int, payload: ByteArray?, off: Int, len: Int) {
        synchronized(writeLock) {
            output.writeByte(type)
            output.writeInt(len)
            if (len > 0) output.write(payload, off, len)
            output.flush()
        }
    }

    /** 阻塞读取一帧；对端关闭时抛 IOException。 */
    @Throws(IOException::class)
    fun read(): Frame {
        val type = input.readUnsignedByte()
        val len = input.readInt()
        if (len < 0 || len > Proto.MAX_FRAME) {
            throw IOException("帧长度非法: $len")
        }
        val data = ByteArray(len)
        if (len > 0) input.readFully(data)
        return Frame(type, data)
    }

    /**
     * 设置读超时。注意：TLS 连接上忽略该设置。
     *
     * SunJSSE 的 SSLSocket 在一次读超时后可能把连接标记为已关闭，
     * 后续读写会报 "Socket closed" / "Connection or outbound has closed"，
     * 所以中继（TLS）模式下宁可依赖上层心跳与 TTL，也不做超时读。
     */
    @Throws(IOException::class)
    fun setTimeout(ms: Int) {
        if (sock is SSLSocket) {
            sock.setSoTimeout(0)
            return
        }
        sock.setSoTimeout(ms)
    }

    fun close() {
        try {
            output.flush()
        } catch (_: Exception) {
        }
        try {
            sock.close()
        } catch (_: Exception) {
        }
    }

    /* ================= payload 写入 ================= */

    class W {
        private val bo = ByteArrayOutputStream(256)
        private val out = DataOutputStream(bo)

        fun i(v: Int): W {
            try {
                out.writeInt(v)
            } catch (_: IOException) {
            }
            return this
        }

        fun l(v: Long): W {
            try {
                out.writeLong(v)
            } catch (_: IOException) {
            }
            return this
        }

        fun f(v: Float): W {
            try {
                out.writeFloat(v)
            } catch (_: IOException) {
            }
            return this
        }

        fun raw(a: ByteArray?): W {
            try {
                out.write(a)
            } catch (_: IOException) {
            }
            return this
        }

        fun raw(a: ByteArray?, off: Int, len: Int): W {
            try {
                out.write(a, off, len)
            } catch (_: IOException) {
            }
            return this
        }

        fun bytes(a: ByteArray?): W {
            val n = if (a == null) 0 else a.size
            i(n)
            if (n > 0) raw(a)
            return this
        }

        fun utf(s: String?): W {
            val a = if (s == null) ByteArray(0) else s.toByteArray(Link.UTF8)
            return bytes(a)
        }

        fun toByteArray(): ByteArray {
            return bo.toByteArray()
        }
    }

    /* ================= payload 读取 ================= */

    class R(data: ByteArray?) {
        private val d: ByteArray = data ?: ByteArray(0)
        private var p = 0

        fun remaining(): Int {
            return d.size - p
        }

        fun i(): Int {
            if (p + 4 > d.size) throw IllegalArgumentException("payload 越界")
            val v = ((d[p].toInt() and 0xFF) shl 24) or ((d[p + 1].toInt() and 0xFF) shl 16) or
                    ((d[p + 2].toInt() and 0xFF) shl 8) or (d[p + 3].toInt() and 0xFF)
            p += 4
            return v
        }

        fun l(): Long {
            val hi = i().toLong() and 0xFFFFFFFFL
            val lo = i().toLong() and 0xFFFFFFFFL
            return (hi shl 32) or lo
        }

        fun f(): Float {
            return Float.fromBits(i())
        }

        fun bytes(): ByteArray {
            val n = i()
            if (n < 0 || p + n > d.size) throw IllegalArgumentException("payload 越界 n=" + n)
            val a = ByteArray(n)
            System.arraycopy(d, p, a, 0, n)
            p += n
            return a
        }

        fun utf(): String {
            return String(bytes(), Link.UTF8)
        }
    }
}
