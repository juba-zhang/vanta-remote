package com.vanta.remote.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.util.regex.Pattern
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 中继客户端：连中继服务器、登记设备码/PIN、等对端配对。
 *
 * 纯 Java、无 Android 依赖，桌面测试可直接复用。
 *
 * 与 [Link] 的关系：配对完成后把同一个 Socket 交给 Link，后续跑的就是原样的飞鱼协议，
 * 所以「局域网直连」和「公网中继」对上层会话代码完全透明。
 *
 * TLS 采用「首次使用即信任」(TOFU)：首次连接拿到服务端证书 SHA-256 指纹，
 * 由上层决定是否记住；之后每次连接都比对，指纹不一致立即断开，防中间人。
 */
object RelayClient {

    /** 证书指纹与预期不符。 */
    class PinMismatchException(
        @JvmField val expected: String,
        @JvmField val actual: String
    ) : IOException("中继证书指纹不匹配\n预期: " + expected + "\n实际: " + actual)

    /** 连接结果：Socket + 服务端证书指纹（明文时为 null）。 */
    class Opened(
        @JvmField val socket: Socket,
        @JvmField val fingerprint: String?
    )

    /**
     * 建立到中继的传输连接（含 TLS 握手），但还没登记设备码。
     *
     * @param expectedFingerprint 已记住的证书指纹；null 表示首次连接（TOFU）
     */
    @JvmStatic
    @Throws(IOException::class)
    fun open(
        host: String,
        port: Int,
        tls: Boolean,
        expectedFingerprint: String?,
        connectTimeoutMs: Int
    ): Opened {
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.setTcpNoDelay(true)
        } catch (e: IOException) {
            try {
                raw.close()
            } catch (_: Throwable) {
            }
            throw IOException("连不上中继 " + host + ":" + port + "（" + e.message + "）")
        }
        if (!tls) {
            return Opened(raw, null)
        }

        val captured = arrayOfNulls<Certificate>(1)
        try {
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                }

                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    if (chain != null && chain.isNotEmpty()) captured[0] = chain[0]
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> {
                    return emptyArray()
                }
            }), null)
            val f = ctx.socketFactory
            val ss = f.createSocket(raw, host, port, true) as SSLSocket
            // 与服务端保持一致：只用 TLSv1.2（TLS1.3 的 post-handshake 票证在部分组合下会干扰读写）
            ss.enabledProtocols = arrayOf("TLSv1.2")
            ss.startHandshake()

            var cert: Certificate? = captured[0]
            if (cert == null) {
                val chain = ss.session.peerCertificates
                if (chain != null && chain.isNotEmpty()) cert = chain[0]
            }
            if (cert == null) throw IOException("TLS 握手完成但拿不到服务端证书")
            val fp = sha256(cert.encoded)

            if (expectedFingerprint != null && normalize(expectedFingerprint) != normalize(fp)) {
                try {
                    ss.close()
                } catch (_: Throwable) {
                }
                throw PinMismatchException(expectedFingerprint, fp)
            }
            return Opened(ss, fp)
        } catch (e: PinMismatchException) {
            throw e
        } catch (e: IOException) {
            try {
                raw.close()
            } catch (_: Throwable) {
            }
            throw IOException("TLS 连接失败: " + e.message)
        } catch (e: Exception) {
            try {
                raw.close()
            } catch (_: Throwable) {
            }
            throw IOException("TLS 初始化失败: " + e)
        }
    }

    /**
     * 登记设备码并等待配对结果。
     *
     * @param role host = 被控端（登记后等控制端），ctrl = 控制端（立即返回 PAIRED 或 ERR）
     */
    @JvmStatic
    @Throws(IOException::class)
    fun pair(socket: Socket, role: String, device: String, pin: String, name: String?, timeoutMs: Int) {
        socket.setSoTimeout(timeoutMs)
        val out: OutputStream = socket.getOutputStream()
        val safeName = if (name == null || name.isEmpty()) "device" else name.replace(' ', '_')
        out.write(("FYR1 " + role + " " + device + " " + pin + " " + safeName + "\n").toByteArray(Link.UTF8))
        out.flush()

        var line = readLine(socket.getInputStream(), 600) ?: throw IOException("中继没有响应就断开了")
        line = line.trim()
        if (line.startsWith("ERR")) {
            throw IOException("中继拒绝: " + explain(line))
        }
        if (line == "OK") {
            if ("ctrl" == role) {
                // 理论上控制端不会先收到 OK，兼容一下
                line = readLine(socket.getInputStream(), 600) ?: throw IOException("中继断开")
                line = line.trim()
            } else {
                return // host：已登记，等 awaitPair
            }
        }
        if (!line.startsWith("PAIRED")) {
            throw IOException("中继返回了意外应答: " + line)
        }
    }

    /** 被控端专用：阻塞等待控制端接入（期间忽略中继发来的 PING 心跳）。 */
    @JvmStatic
    @Throws(IOException::class)
    fun awaitPair(socket: Socket, timeoutMs: Int) {
        // 注意：TLS 连接不做读超时（SunJSSE 超时读会破坏连接），这里用阻塞读 + 心跳行
        socket.setSoTimeout(0)
        while (true) {
            var line = readLine(socket.getInputStream(), 600) ?: throw IOException("中继连接已断开")
            line = line.trim()
            if (line.isEmpty() || line == "PING") continue
            if (line.startsWith("ERR")) throw IOException("中继: " + explain(line))
            if (line.startsWith("PAIRED")) return
            throw IOException("中继返回了意外应答: " + line)
        }
    }

    private fun explain(errLine: String): String {
        val p = Pattern.compile("\\s+").split(errLine, 3)
        val code = if (p.size > 1) p[1] else ""
        val msg = if (p.size > 2) p[2] else errLine
        return when (code) {
            "nohost" ->
                if (msg.contains("使用过")) {
                    "该设备码已被使用过（一次性设备码模式），被控端会自动换新码"
                } else {
                    "被控端还没在中继登记（先在手机上启动被控服务）"
                }
            "badpin" -> "PIN 错误"
            "busy" -> "该设备已有控制端在线"
            "timeout" -> "被控端等待超时，请重新启动被控服务"
            "replaced" -> "同一设备码有新连接，本连接已断开"
            "used" -> "该设备码已被使用过（一次性设备码模式），被控端会自动换新码"
            "full" -> "中继同时托管的被控端已达上限"
            "nolist" -> "该中继未开启设备列表查询（服务端加 --allow-list）"
            else -> msg
        }
    }

    /**
     * 逐字节读一行，确保不会多读（后面还要交给 Link 用）。
     * 注意：必须按字节收齐再整体按 UTF-8 解码——直接 (char) byte 会把中文拆成乱码，
     * 而中继的 ERR 说明里带中文（例如「该设备码已使用过」），乱码后就没法按关键字判断了。
     */
    @Throws(IOException::class)
    private fun readLine(input: InputStream, maxLen: Int): String? {
        val bo = ByteArrayOutputStream(64)
        while (bo.size() < maxLen) {
            val c = input.read()
            if (c < 0) return if (bo.size() == 0) null else String(bo.toByteArray(), Link.UTF8)
            if (c == '\n'.code) return String(bo.toByteArray(), Link.UTF8)
            if (c != '\r'.code) bo.write(c)
        }
        return String(bo.toByteArray(), Link.UTF8)
    }

    private fun normalize(fp: String?): String {
        return if (fp == null) "" else fp.replace(":", "").replace(" ", "").uppercase(java.util.Locale.getDefault())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun sha256(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val d = md.digest(data)
        val sb = StringBuilder()
        for (i in d.indices) {
            if (i > 0) sb.append(':')
            sb.append(String.format("%02X", d[i]))
        }
        return sb.toString()
    }
}
