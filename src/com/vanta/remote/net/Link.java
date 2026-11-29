package com.vanta.remote.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.Charset;

/** 一条帧流的读写端点。写操作带锁，可被视频线程与输入线程共用。 */
public final class Link {

    public static final Charset UTF8 = Charset.forName("UTF-8");

    public static final class Frame {
        public final int type;
        public final byte[] data;

        Frame(int type, byte[] data) {
            this.type = type;
            this.data = data;
        }
    }

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final Object writeLock = new Object();

    public Link(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        try {
            socket.setSendBufferSize(512 * 1024);
            socket.setReceiveBufferSize(512 * 1024);
        } catch (Exception ignored) {
        }
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 256 * 1024));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 256 * 1024));
    }

    public Socket socket() {
        return socket;
    }

    public void send(int type, byte[] payload) throws IOException {
        send(type, payload, 0, payload == null ? 0 : payload.length);
    }

    public void send(int type, byte[] payload, int off, int len) throws IOException {
        synchronized (writeLock) {
            out.writeByte(type);
            out.writeInt(len);
            if (len > 0) out.write(payload, off, len);
            out.flush();
        }
    }

    /** 阻塞读取一帧；对端关闭时抛 IOException。 */
    public Frame read() throws IOException {
        int type = in.readUnsignedByte();
        int len = in.readInt();
        if (len < 0 || len > Proto.MAX_FRAME) {
            throw new IOException("帧长度非法: " + len);
        }
        byte[] data = new byte[len];
        if (len > 0) in.readFully(data);
        return new Frame(type, data);
    }

    /**
     * 设置读超时。注意：TLS 连接上忽略该设置。
     *
     * SunJSSE 的 SSLSocket 在一次读超时后可能把连接标记为已关闭，
     * 后续读写会报 "Socket closed" / "Connection or outbound has closed"，
     * 所以中继（TLS）模式下宁可依赖上层心跳与 TTL，也不做超时读。
     */
    public void setTimeout(int ms) throws IOException {
        if (socket instanceof javax.net.ssl.SSLSocket) {
            socket.setSoTimeout(0);
            return;
        }
        socket.setSoTimeout(ms);
    }

    public void close() {
        try {
            out.flush();
        } catch (Exception ignored) {
        }
        try {
            socket.close();
        } catch (Exception ignored) {
        }
    }

    /* ================= payload 写入 ================= */

    public static final class W {
        private final ByteArrayOutputStream bo = new ByteArrayOutputStream(256);
        private final DataOutputStream out = new DataOutputStream(bo);

        public W i(int v) {
            try {
                out.writeInt(v);
            } catch (IOException ignored) {
            }
            return this;
        }

        public W l(long v) {
            try {
                out.writeLong(v);
            } catch (IOException ignored) {
            }
            return this;
        }

        public W f(float v) {
            try {
                out.writeFloat(v);
            } catch (IOException ignored) {
            }
            return this;
        }

        public W raw(byte[] a) {
            try {
                out.write(a);
            } catch (IOException ignored) {
            }
            return this;
        }

        public W raw(byte[] a, int off, int len) {
            try {
                out.write(a, off, len);
            } catch (IOException ignored) {
            }
            return this;
        }

        public W bytes(byte[] a) {
            int n = a == null ? 0 : a.length;
            i(n);
            if (n > 0) raw(a);
            return this;
        }

        public W utf(String s) {
            byte[] a = s == null ? new byte[0] : s.getBytes(UTF8);
            return bytes(a);
        }

        public byte[] toByteArray() {
            return bo.toByteArray();
        }
    }

    /* ================= payload 读取 ================= */

    public static final class R {
        private final byte[] d;
        private int p;

        public R(byte[] d) {
            this.d = d == null ? new byte[0] : d;
        }

        public int remaining() {
            return d.length - p;
        }

        public int i() {
            if (p + 4 > d.length) throw new IllegalArgumentException("payload 越界");
            int v = ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
            p += 4;
            return v;
        }

        public long l() {
            long hi = i() & 0xFFFFFFFFL;
            long lo = i() & 0xFFFFFFFFL;
            return (hi << 32) | lo;
        }

        public float f() {
            return Float.intBitsToFloat(i());
        }

        public byte[] bytes() {
            int n = i();
            if (n < 0 || p + n > d.length) throw new IllegalArgumentException("payload 越界 n=" + n);
            byte[] a = new byte[n];
            System.arraycopy(d, p, a, 0, n);
            p += n;
            return a;
        }

        public String utf() {
            return new String(bytes(), UTF8);
        }
    }
}
