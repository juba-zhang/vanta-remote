package com.vanta.remote.host

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream

/**
 * 常驻 root shell。
 *
 * 用一条 `su` 进程复用执行命令，避免每次注入都重新申请 root（Magisk 每次 su 都有开销，
 * 频繁 su 还会反复弹授权框）。命令与输出用 marker 对齐。
 */
class RootShell private constructor() {

    private var proc: Process? = null
    private var out: OutputStream? = null
    private var input: BufferedReader? = null
    private var seq: Int = 0

    private fun ensureStarted() {
        val current = proc
        if (current != null && current.isAlive) return
        val variants = arrayOf(
            arrayOf("su"),
            arrayOf("su", "-c", "sh"),
            arrayOf("su", "-s", "/system/bin/sh")
        )
        for (v in variants) {
            var p: Process? = null
            try {
                val started = ProcessBuilder(*v).redirectErrorStream(true).start()
                p = started
                val o = started.outputStream
                val r = BufferedReader(InputStreamReader(started.inputStream), 1)
                o.write("echo __probe_ok__\n".toByteArray(Charsets.UTF_8))
                o.flush()
                val deadline = System.currentTimeMillis() + 15000
                var ok = false
                while (System.currentTimeMillis() < deadline) {
                    if (r.ready()) {
                        val line = r.readLine() ?: break
                        if (line.contains("__probe_ok__")) {
                            ok = true
                            break
                        }
                    } else {
                        if (!started.isAlive) break
                        Thread.sleep(15)
                    }
                }
                if (ok) {
                    proc = started
                    out = o
                    input = r
                    return
                }
                try {
                    started.destroy()
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
                try {
                    p?.destroy()
                } catch (_: Throwable) {
                }
            }
        }
        throw IOException("无法启动 root shell（设备未 root 或未授权）")
    }

    /** 执行一条命令并返回 stdout 文本。 */
    @Synchronized
    @Throws(IOException::class)
    fun run(cmd: String, timeoutMs: Int): String {
        ensureStarted()
        val id = ++seq
        val marker = "__fy_done_" + id + "__"
        // ensureStarted() 成功后 out / input 必非 null，与 Java 版语义一致
        val o = out!!
        val r = input!!
        try {
            o.write((cmd + "\n").toByteArray(Charsets.UTF_8))
            o.write(("echo " + marker + "\n").toByteArray(Charsets.UTF_8))
            o.flush()
        } catch (e: IOException) {
            close()
            throw e
        }
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (r.ready()) {
                val line = r.readLine() ?: run {
                    close()
                    throw IOException("root shell 已退出")
                }
                if (line.contains(marker)) return sb.toString()
                sb.append(line).append('\n')
            } else {
                try {
                    Thread.sleep(8)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        throw IOException("root 命令超时: " + cmd)
    }

    /** 用于启动长时间运行的后台进程，不等待输出。 */
    @Synchronized
    @Throws(IOException::class)
    fun exec(cmd: String): Process {
        return ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
    }

    @Synchronized
    fun close() {
        try {
            proc?.destroy()
        } catch (_: Throwable) {
        }
        proc = null
        out = null
        input = null
    }

    companion object {
        private var instance: RootShell? = null

        @JvmStatic
        @Synchronized
        fun get(): RootShell {
            var i = instance
            if (i == null) {
                i = RootShell()
                instance = i
            }
            return i
        }

        /** 一次性检测 root 可用性（会触发 su 授权框）。 */
        @JvmStatic
        fun available(): Boolean {
            var p: Process? = null
            try {
                val started = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                p = started
                val r = BufferedReader(InputStreamReader(started.inputStream))
                val deadline = System.currentTimeMillis() + 15000
                val sb = StringBuilder()
                while (System.currentTimeMillis() < deadline) {
                    if (r.ready()) {
                        val line = r.readLine() ?: break
                        sb.append(line).append('\n')
                    } else {
                        if (!started.isAlive && !r.ready()) break
                        Thread.sleep(20)
                    }
                }
                return sb.toString().contains("uid=0")
            } catch (_: Throwable) {
                return false
            } finally {
                try {
                    p?.destroy()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
