package com.vanta.remote.net

import java.io.InputStream

/**
 * 控制端 -> 被控端 的文件推送。
 *
 * 纯 Java、无 Android 依赖，桌面测试客户端也能复用同一份实现。
 * 分块大小 48 KB，单帧远小于 Proto.MAX_FRAME。
 */
object FileSender {

    const val CHUNK = 48 * 1024

    interface Listener {
        fun onProgress(name: String?, sent: Long, total: Long)

        fun onDone(name: String?, ok: Boolean, msg: String)
    }

    /**
     * @param name  传给被控端的文件名
     * @param in    数据源（调用方负责关闭）
     * @param size  预期总长度（未知时传 -1）
     */
    /** 被控端回报的续传偏移；-1 = 未收到（老版本被控端）。 */
    @Volatile
    var resumeOffset: Long = -1L
        private set

    @Volatile
    private var resumeReady = false

    /** 控制端读线程收到 T_FILE_RESUME 时调用。 */
    @JvmStatic
    fun onResume(existing: Long) {
        resumeOffset = existing
        resumeReady = true
    }

    /**
     * @param name  传给被控端的文件名
     * @param in    数据源（调用方负责关闭）
     * @param size  预期总长度（未知时传 -1）
     */
    @JvmStatic
    fun send(link: Link, name: String?, input: InputStream, size: Long, l: Listener?): Boolean {
        resumeOffset = -1L
        resumeReady = false
        var sent = 0L
        try {
            val begin = Link.W()
            begin.utf(name).l(size)
            link.send(Proto.T_FILE_BEGIN, begin.toByteArray())

            // 被控端收到 BEGIN 后会回一帧 RESUME；等 1.5s，老版本没有就从头传
            val deadline = System.currentTimeMillis() + 1500L
            while (!resumeReady && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                }
            }
            if (resumeReady && resumeOffset > 0) {
                var skip = resumeOffset
                val buf0 = ByteArray(64 * 1024)
                while (skip > 0) {
                    val n = input.read(buf0, 0, minOf(skip, buf0.size.toLong()).toInt())
                    if (n <= 0) break
                    skip -= n
                }
                sent = resumeOffset - skip
            }

            val buf = ByteArray(CHUNK)
            var lastReport = -1L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                val chunk = Link.W()
                chunk.bytes(trim(buf, n))
                link.send(Proto.T_FILE_CHUNK, chunk.toByteArray())
                sent += n
                if (size > 0) {
                    val pct = sent * 100 / size
                    if (pct >= lastReport + 5) {
                        lastReport = pct
                        l?.onProgress(name, sent, size)
                    }
                }
            }
            link.send(Proto.T_FILE_END, ByteArray(0))
            l?.onDone(name, true, sent.toString() + " 字节")
            return true
        } catch (t: Throwable) {
            l?.onDone(name, false, t.toString())
            return false
        }
    }

    private fun trim(buf: ByteArray, n: Int): ByteArray {
        if (n == buf.size) return buf
        val r = ByteArray(n)
        System.arraycopy(buf, 0, r, 0, n)
        return r
    }
}
