package com.vanta.remote.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 中继客户端：连中继服务器、登记设备码/PIN、等对端配对。
 *
 * 纯 Java、无 Android 依赖，桌面测试可直接复用。
 *
 * 与 {@link Link} 的关系：配对完成后把同一个 Socket 交给 Link，后续跑的就是原样的飞鱼协议，
 * 所以「局域网直连」和「公网中继」对上层会话代码完全透明。
 *
 * TLS 采用「首次使用即信任」(TOFU)：首次连接拿到服务端证书 SHA-256 指纹，
 * 由上层决定是否记住；之后每次连接都比对，指纹不一致立即断开，防中间人。
 */
public final class RelayClient {

    /** 证书指纹与预期不符。 */
    public static final class PinMismatchException extends IOException {
        public final String expected;
        public final String actual;

        public PinMismatchException(String expected, String actual) {
            super("中继证书指纹不匹配\n预期: " + expected + "\n实际: " + actual);
            this.expected = expected;
            this.actual = actual;
        }
    }

    /** 连接结果：Socket + 服务端证书指纹（明文时为 null）。 */
    public static final class Opened {
        public final Socket socket;
        public final String fingerprint;

        Opened(Socket socket, String fingerprint) {
            this.socket = socket;
            this.fingerprint = fingerprint;
        }
    }

    private RelayClient() {
    }

    /**
     * 建立到中继的传输连接（含 TLS 握手），但还没登记设备码。
     *
     * @param expectedFingerprint 已记住的证书指纹；null 表示首次连接（TOFU）
     */
    public static Opened open(String host, int port, boolean tls, String expectedFingerprint,
                              int connectTimeoutMs) throws IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            raw.setTcpNoDelay(true);
        } catch (IOException e) {
            try {
                raw.close();
            } catch (Throwable ignored) {
            }
            throw new IOException("连不上中继 " + host + ":" + port + "（" + e.getMessage() + "）");
        }
        if (!tls) {
            return new Opened(raw, null);
        }

        final Certificate[] captured = new Certificate[1];
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    if (chain != null && chain.length > 0) captured[0] = chain[0];
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, null);
            SSLSocketFactory f = ctx.getSocketFactory();
            SSLSocket ss = (SSLSocket) f.createSocket(raw, host, port, true);
            // 与服务端保持一致：只用 TLSv1.2（TLS1.3 的 post-handshake 票证在部分组合下会干扰读写）
            ss.setEnabledProtocols(new String[]{"TLSv1.2"});
            ss.startHandshake();

            Certificate cert = captured[0];
            if (cert == null) {
                Certificate[] chain = ss.getSession().getPeerCertificates();
                if (chain != null && chain.length > 0) cert = chain[0];
            }
            if (cert == null) throw new IOException("TLS 握手完成但拿不到服务端证书");
            String fp = sha256(cert.getEncoded());

            if (expectedFingerprint != null && !normalize(expectedFingerprint).equals(normalize(fp))) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
                throw new PinMismatchException(expectedFingerprint, fp);
            }
            return new Opened(ss, fp);
        } catch (PinMismatchException e) {
            throw e;
        } catch (IOException e) {
            try {
                raw.close();
            } catch (Throwable ignored) {
            }
            throw new IOException("TLS 连接失败: " + e.getMessage());
        } catch (Exception e) {
            try {
                raw.close();
            } catch (Throwable ignored) {
            }
            throw new IOException("TLS 初始化失败: " + e);
        }
    }

    /**
     * 登记设备码并等待配对结果。
     *
     * @param role host = 被控端（登记后等控制端），ctrl = 控制端（立即返回 PAIRED 或 ERR）
     */
    public static void pair(Socket socket, String role, String device, String pin,
                            String name, int timeoutMs) throws IOException {
        socket.setSoTimeout(timeoutMs);
        OutputStream out = socket.getOutputStream();
        String safeName = name == null || name.length() == 0 ? "device" : name.replace(' ', '_');
        out.write(("FYR1 " + role + " " + device + " " + pin + " " + safeName + "\n").getBytes("UTF-8"));
        out.flush();

        String line = readLine(socket.getInputStream(), 600);
        if (line == null) throw new IOException("中继没有响应就断开了");
        line = line.trim();
        if (line.startsWith("ERR")) {
            throw new IOException("中继拒绝: " + explain(line));
        }
        if ("OK".equals(line)) {
            if ("ctrl".equals(role)) {
                // 理论上控制端不会先收到 OK，兼容一下
                line = readLine(socket.getInputStream(), 600);
                if (line == null) throw new IOException("中继断开");
                line = line.trim();
            } else {
                return; // host：已登记，等 awaitPair
            }
        }
        if (!line.startsWith("PAIRED")) {
            throw new IOException("中继返回了意外应答: " + line);
        }
    }

    /** 被控端专用：阻塞等待控制端接入（期间忽略中继发来的 PING 心跳）。 */
    public static void awaitPair(Socket socket, int timeoutMs) throws IOException {
        // 注意：TLS 连接不做读超时（SunJSSE 超时读会破坏连接），这里用阻塞读 + 心跳行
        socket.setSoTimeout(0);
        while (true) {
            String line = readLine(socket.getInputStream(), 600);
            if (line == null) throw new IOException("中继连接已断开");
            line = line.trim();
            if (line.length() == 0 || "PING".equals(line)) continue;
            if (line.startsWith("ERR")) throw new IOException("中继: " + explain(line));
            if (line.startsWith("PAIRED")) return;
            throw new IOException("中继返回了意外应答: " + line);
        }
    }

    private static String explain(String errLine) {
        String[] p = errLine.split("\\s+", 3);
        String code = p.length > 1 ? p[1] : "";
        String msg = p.length > 2 ? p[2] : errLine;
        switch (code) {
            case "nohost":
                if (msg.contains("使用过")) {
                    return "该设备码已被使用过（一次性设备码模式），被控端会自动换新码";
                }
                return "被控端还没在中继登记（先在手机上启动被控服务）";
            case "badpin":
                return "PIN 错误";
            case "busy":
                return "该设备已有控制端在线";
            case "timeout":
                return "被控端等待超时，请重新启动被控服务";
            case "replaced":
                return "同一设备码有新连接，本连接已断开";
            case "used":
                return "该设备码已被使用过（一次性设备码模式），被控端会自动换新码";
            case "full":
                return "中继同时托管的被控端已达上限";
            case "nolist":
                return "该中继未开启设备列表查询（服务端加 --allow-list）";
            default:
                return msg;
        }
    }

    /**
     * 逐字节读一行，确保不会多读（后面还要交给 Link 用）。
     * 注意：必须按字节收齐再整体按 UTF-8 解码——直接 (char) byte 会把中文拆成乱码，
     * 而中继的 ERR 说明里带中文（例如「该设备码已使用过」），乱码后就没法按关键字判断了。
     */
    private static String readLine(InputStream in, int maxLen) throws IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(64);
        while (bo.size() < maxLen) {
            int c = in.read();
            if (c < 0) return bo.size() == 0 ? null : new String(bo.toByteArray(), Link.UTF8);
            if (c == '\n') return new String(bo.toByteArray(), Link.UTF8);
            if (c != '\r') bo.write(c);
        }
        return new String(bo.toByteArray(), Link.UTF8);
    }

    private static String normalize(String fp) {
        return fp == null ? "" : fp.replace(":", "").replace(" ", "").toUpperCase();
    }

    public static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format("%02X", d[i]));
        }
        return sb.toString();
    }
}
