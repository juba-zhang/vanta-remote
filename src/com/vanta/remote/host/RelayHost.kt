package com.vanta.remote.host

import android.content.Context
import android.os.Build
import com.vanta.remote.net.RelayClient
import java.net.Socket

/**
 * 被控端的中继模式：主动连到公网中继登记设备码，等控制端接入，
 * 然后把这根 socket 当作「一条普通连接」交给 [Session] —— 业务协议与局域网模式完全一致。
 *
 * 断线自动重连（指数退避），方便无人值守。
 */
class RelayHost(
    ctx: Context,
    private val pin: String,
    private val relayHost: String,
    private val relayPort: Int,
    private val tls: Boolean,
    device: String?,
    private val log: Log
) {

    interface Log {
        fun log(s: String)
    }

    private val ctx: Context = ctx.applicationContext

    @Volatile
    private var device: String = device ?: ""

    /** 中继侧已经校验过 PIN，这里给会话层一个常量 gate */
    private val sessionGate: PinGate = object : PinGate {
        override fun currentPin(): String {
            return pin
        }

        override fun expired(): Boolean {
            return false
        }
    }

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var socket: Socket? = null

    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        val t = Thread(object : Runnable {
            override fun run() {
                loop()
            }
        }, "fy-relay-host")
        thread = t
        t.isDaemon = true
        t.start()
    }

    fun stop() {
        running = false
        val s = socket
        if (s != null) {
            try {
                s.close()
            } catch (_: Throwable) {
            }
        }
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        var backoff = 2000L
        while (running) {
            var s: Socket? = null
            var session: Session? = null
            var paired = false
            try {
                val pinned = ctx.getSharedPreferences("fy", Context.MODE_PRIVATE)
                    .getString(PREF_FP, null)
                val code = currentDevice()
                log.log("连接中继 " + relayHost + ":" + relayPort + (if (tls) "（TLS）" else "（明文）"))
                val o = RelayClient.open(relayHost, relayPort, tls, pinned, 10000)
                val sk = o.socket
                s = sk
                socket = sk
                if (o.fingerprint != null && pinned == null) {
                    ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).edit()
                        .putString(PREF_FP, o.fingerprint).apply()
                    log.log("首次连接，已记住中继证书指纹: " + o.fingerprint)
                }
                RelayClient.pair(sk, "host", code, pin, Build.MODEL, 10000)
                HostCore.running = true
                // 不再把 HostCore.port 改成中继端口：局域网监听现在与中继并存，
                // 这里的端口只代表「本机监听端口」，界面与上报都用它。
                HostCore.notifyChanged()
                log.log("已在中继登记，设备码 " + code + "，等待控制端接入 …")

                RelayClient.awaitPair(sk, 0)
                paired = true
                log.log("控制端已通过中继接入")
                HostCore.clientConnected = true
                HostCore.clientInfo = "控制端 @ 中继"
                HostCore.notifyChanged()

                val ses = Session(ctx, sk, sessionGate, "relay")
                session = ses
                if (!ses.handshake()) {
                    log.log("中继透传的应用层握手失败")
                    ses.close(null)
                    session = null
                } else {
                    ses.start()
                    while (running && ses.isAlive()) {
                        try {
                            Thread.sleep(500)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                    ses.close("中继会话结束")
                    session = null
                }
                backoff = 2000
            } catch (e: RelayClient.PinMismatchException) {
                log.log("中继证书指纹变了，已断开以防中间人：\n" + e.message
                        + "\n若你确认换过中继证书，请到设置里清除指纹")
                backoff = 30000
            } catch (t: Throwable) {
                if (running) {
                    val msg: String = t.message.toString()
                    if (msg.contains("一次性设备码")) {
                        // 一次性设备码：这个码已被用掉，立刻换新码重新登记
                        log.log("设备码已被使用过，自动更换新码后重新登记")
                        HostCore.rotateDeviceCode(ctx)
                        backoff = 1000
                    } else {
                        log.log("中继异常: " + msg)
                    }
                }
            } finally {
                val cur = session
                if (cur != null) cur.close(null)
                socket = null
                if (s != null) {
                    try {
                        s.close()
                    } catch (_: Throwable) {
                    }
                }
                HostCore.clientConnected = false
                HostCore.clientInfo = ""
                HostCore.notifyChanged()
                if (paired && HostCore.oneTimeCode) {
                    // 一次性设备码：一次会话用完即换，控制端下次要用新码
                    HostCore.rotateDeviceCode(ctx)
                    backoff = 1000
                }
            }
            if (!running) break
            try {
                Thread.sleep(backoff)
            } catch (_: InterruptedException) {
                break
            }
            backoff = Math.min(30000L, backoff * 2)
        }
        HostCore.running = false
        HostCore.notifyChanged()
        log.log("中继模式已停止")
    }

    /** 当前应登记的设备码：一次性模式以 HostCore 里的实时值为准（会被自动轮换）。 */
    private fun currentDevice(): String {
        val live = HostCore.deviceCode
        if (live.length > 0) return live
        return device
    }

    companion object {
        private const val PREF_FP = "relay_fp"

        /** 清掉记住的中继证书指纹。 */
        @JvmStatic
        fun clearFingerprint(ctx: Context) {
            ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).edit().remove(PREF_FP).apply()
        }

        @JvmStatic
        fun fingerprint(ctx: Context): String? {
            return ctx.getSharedPreferences("fy", Context.MODE_PRIVATE).getString(PREF_FP, null)
        }
    }
}
