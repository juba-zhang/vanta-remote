package com.vanta.remote.host

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

/**
 * 被控端抓屏：用系统自带 screenrecord 把 H.264 直接吐到 stdout，走硬件编码，几乎不占 CPU。
 *
 * 注意：
 *  - screenrecord 单次最长 180 秒（非 debuggable 固件），这里到点自动重启；
 *  - 旋转屏幕时编码器会重启，输出里出现新的 SPS，NalParser 会自动发新的 VIDEO_CONFIG；
 *  - stderr 必须与 stdout 分开，否则错误信息会污染码流；
 *  - 码率/分辨率可在会话中被控制端改（setParams），通过重启编码进程生效。
 */
class Capturer(private val exec: Exec, initialBitrate: Int, private val sink: Sink) {

    interface Exec {
        @Throws(IOException::class)
        fun run(shellCmd: String): Process
    }

    interface Sink {
        fun onConfig(sps: ByteArray, pps: ByteArray, width: Int, height: Int)

        fun onAccessUnit(avcc: ByteArray, keyframe: Boolean)

        fun onLog(msg: String)
    }

    @Volatile
    private var bitrateValue: Int = if (initialBitrate <= 0) 8000000 else initialBitrate
    @Volatile
    private var divisorValue: Int = 1
    @Volatile
    private var displayW: Int = 0
    @Volatile
    private var displayH: Int = 0

    @Volatile
    private var running: Boolean = false
    @Volatile
    private var proc: Process? = null
    private var thread: Thread? = null
    private var failures: Int = 0

    /** 本次中断是我们为了要关键帧 / 改参数而主动触发的，不算失败 */
    @Volatile
    private var killRequested: Boolean = false

    fun start() {
        if (running) return
        running = true
        val t = Thread(Runnable { loop() }, "fy-capture")
        t.isDaemon = true
        thread = t
        t.start()
    }

    fun stop() {
        running = false
        killProc()
        thread?.interrupt()
        thread = null
    }

    fun isRunning(): Boolean {
        return running
    }

    fun bitrate(): Int {
        return bitrateValue
    }

    fun divisor(): Int {
        return divisorValue
    }

    /** 屏幕原始分辨率，用于换算实际抓屏尺寸。 */
    fun setDisplaySize(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            displayW = w
            displayH = h
        }
    }

    /** 会话中调整画质：bitrate 生效；divisor 为整数分频（屏幕宽高都要能被整除）。 */
    @Synchronized
    fun setParams(newBitrate: Int, newDivisor: Int) {
        val changed = (newBitrate > 0 && newBitrate != bitrateValue) ||
                (newDivisor > 0 && newDivisor != divisorValue)
        if (newBitrate > 0) bitrateValue = newBitrate
        if (newDivisor > 0) divisorValue = newDivisor
        if (!changed) return
        val size = actualSize()
        sink.onLog("画质切换: " + (bitrateValue / 1000) + " kbps, 分频 1/" + divisorValue +
                (if (divisorValue > 1 && size == null) "（该分频不可用，回退原生分辨率）" else ""))
        restart()
    }

    /** 让被控端立刻产生新的关键帧（新的 SPS + IDR）：重启编码进程。 */
    fun requestKeyframe() {
        restart()
    }

    private fun restart() {
        killRequested = true
        killProc()
    }

    private fun killProc() {
        val p = proc
        if (p != null) {
            try {
                p.destroy()
            } catch (_: Throwable) {
            }
        }
    }

    /** 依据分频算出 --size 参数；不能整除（screenrecord 会判定宽高比不符）时返回 null。 */
    private fun actualSize(): IntArray? {
        val d = divisorValue
        val w = displayW
        val h = displayH
        if (d <= 1 || w <= 0 || h <= 0) return null
        if (w % d != 0 || h % d != 0) return null
        val sw = w / d
        val sh = h / d
        if (sw < 240 || sh < 240) return null
        return intArrayOf(sw, sh)
    }

    private fun buildCommand(): String {
        val sb = StringBuilder("screenrecord --output-format=h264")
        sb.append(" --bit-rate ").append(bitrateValue)
        sb.append(" --time-limit 180")
        val size = actualSize()
        if (size != null) {
            sb.append(" --size ").append(size[0]).append('x').append(size[1])
        }
        sb.append(" -")
        return sb.toString()
    }

    private fun loop() {
        sink.onLog("抓屏启动 (" + (bitrateValue / 1000) + " kbps, 分频 1/" + divisorValue + ")")
        while (running) {
            var ok = false
            try {
                captureOnce()
                ok = true
            } catch (t: Throwable) {
                if (killRequested) {
                    ok = true // 主动重启编码，属正常流程
                } else if (running && failures < 3) {
                    sink.onLog("抓屏中断: " + t)
                }
            }
            killRequested = false
            if (!running) break
            if (ok) {
                failures = 0
            } else {
                failures++
                if (failures == 5) {
                    sink.onLog("无法启动 screenrecord：被控端未获得 root 或未授权，请重新连接并在手机上允许 root 请求")
                }
            }
            // 失败退避，最多 8 秒重试一次，避免刷屏和空转
            val sleep = if (failures == 0) 400L else Math.min(8000L, 500L * (1L shl Math.min(failures, 4)))
            try {
                Thread.sleep(sleep)
            } catch (_: InterruptedException) {
                break
            }
        }
        sink.onLog("抓屏已停止")
    }

    @Throws(IOException::class)
    private fun captureOnce() {
        val cmd = buildCommand()
        val p = exec.run(cmd)
        proc = p
        drainErr(p)
        val ins: InputStream = p.inputStream
        val parser = NalParser(object : NalParser.Sink {
            override fun onConfig(sps: ByteArray, pps: ByteArray, width: Int, height: Int) {
                sink.onConfig(sps, pps, width, height)
            }

            override fun onAccessUnit(avcc: ByteArray, keyframe: Boolean) {
                sink.onAccessUnit(avcc, keyframe)
            }

            override fun onLog(msg: String) {
                sink.onLog(msg)
            }
        })
        val b = ByteArray(64 * 1024)
        try {
            while (running) {
                val n = ins.read(b)
                if (n <= 0) break
                parser.feed(b, n)
            }
        } finally {
            try {
                p.destroy()
            } catch (_: Throwable) {
            }
            proc = null
        }
    }

    private fun drainErr(p: Process) {
        Thread(Runnable {
            try {
                val r = BufferedReader(InputStreamReader(p.errorStream, "UTF-8"))
                while (true) {
                    val line = r.readLine() ?: break
                    if (line.length > 0 && !line.startsWith("WARNING")) sink.onLog("screenrecord: " + line)
                }
            } catch (_: Throwable) {
            }
        }, "fy-capture-err").apply { isDaemon = true }.start()
    }
}
