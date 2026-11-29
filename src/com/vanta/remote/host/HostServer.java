package com.vanta.remote.host;

import android.content.Context;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** 局域网监听：同一时间只服务一个控制端。 */
public final class HostServer {

    private final Context ctx;
    private final int port;
    private final PinGate pinGate;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;
    private volatile Session session;

    public HostServer(Context ctx, PinGate pinGate, int port) {
        this.ctx = ctx.getApplicationContext();
        this.pinGate = pinGate;
        this.port = port;
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port), 4);
        running = true;
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "fy-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        HostCore.running = true;
        HostCore.port = port;
        HostCore.pin = pinGate.currentPin();
        HostCore.log("被控端已启动，端口 " + port + "，PIN "
                + (pinGate.currentPin().isEmpty() ? "(无)" : pinGate.currentPin()));
        HostCore.notifyChanged();
    }

    private void acceptLoop() {
        while (running) {
            Socket s = null;
            try {
                s = serverSocket.accept();
                s.setTcpNoDelay(true);
                String ip = s.getInetAddress() == null ? "?" : s.getInetAddress().getHostAddress();
                Session cur = session;
                if (cur != null && cur.isAlive()) {
                    HostCore.log("拒绝 " + ip + "：已有控制端在线");
                    try {
                        s.close();
                    } catch (Throwable ignored) {
                    }
                    continue;
                }
                Session ses = new Session(ctx, s, pinGate, ip);
                if (!ses.handshake()) {
                    ses.close(null);
                    s = null;
                    continue;
                }
                session = ses;
                ses.start();
                HostCore.notifyChanged();
            } catch (Throwable t) {
                if (running) HostCore.log("accept 异常: " + t);
                if (s != null) {
                    try {
                        s.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public void stop() {
        running = false;
        Session cur = session;
        if (cur != null) cur.close("被控端已停止");
        session = null;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Throwable ignored) {
            }
            serverSocket = null;
        }
        HostCore.running = false;
        HostCore.clientConnected = false;
        HostCore.clientInfo = "";
        HostCore.log("被控端已停止");
        HostCore.notifyChanged();
    }
}
