package com.vanta.remote.host

import android.content.Context
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** 局域网监听：同一时间只服务一个控制端。 */
class HostServer(ctx: Context, private val pinGate: PinGate, private val port: Int) {

    private val ctx: Context = ctx.applicationContext

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    @Volatile
    private var running: Boolean = false
    @Volatile
    private var session: Session? = null

    @Throws(IOException::class)
    fun start() {
        val ss = ServerSocket()
        serverSocket = ss
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port), 4)
        running = true
        val t = Thread(object : Runnable {
            override fun run() {
                acceptLoop()
            }
        }, "fy-accept")
        acceptThread = t
        t.isDaemon = true
        t.start()
        HostCore.running = true
        HostCore.port = port
        HostCore.pin = pinGate.currentPin()
        HostCore.log("被控端已启动，端口 " + port + "，PIN "
                + (if (pinGate.currentPin().isEmpty()) "(无)" else pinGate.currentPin()))
        HostCore.notifyChanged()
    }

    private fun acceptLoop() {
        while (running) {
            var s: Socket? = null
            try {
                val sock = serverSocket!!.accept()
                s = sock
                sock.tcpNoDelay = true
                val ia = sock.inetAddress
                val ip: String? = if (ia == null) "?" else ia.hostAddress
                val cur = session
                if (cur != null && cur.isAlive()) {
                    HostCore.log("拒绝 " + ip + "：已有控制端在线")
                    try {
                        sock.close()
                    } catch (_: Throwable) {
                    }
                    continue
                }
                val ses = Session(ctx, sock, pinGate, ip)
                if (!ses.handshake()) {
                    ses.close(null)
                    s = null
                    continue
                }
                session = ses
                ses.start()
                HostCore.notifyChanged()
            } catch (t: Throwable) {
                if (running) HostCore.log("accept 异常: " + t)
                if (s != null) {
                    try {
                        s.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun stop() {
        running = false
        val cur = session
        if (cur != null) cur.close("被控端已停止")
        session = null
        val ss = serverSocket
        if (ss != null) {
            try {
                ss.close()
            } catch (_: Throwable) {
            }
            serverSocket = null
        }
        HostCore.running = false
        HostCore.clientConnected = false
        HostCore.clientInfo = ""
        HostCore.log("被控端已停止")
        HostCore.notifyChanged()
    }
}
