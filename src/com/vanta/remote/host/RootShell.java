package com.vanta.remote.host;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * 常驻 root shell。
 *
 * 用一条 `su` 进程复用执行命令，避免每次注入都重新申请 root（Magisk 每次 su 都有开销，
 * 频繁 su 还会反复弹授权框）。命令与输出用 marker 对齐。
 */
public final class RootShell {

    private static RootShell instance;

    public static synchronized RootShell get() {
        if (instance == null) instance = new RootShell();
        return instance;
    }

    private Process proc;
    private OutputStream out;
    private BufferedReader in;
    private int seq;

    private RootShell() {
    }

    /** 一次性检测 root 可用性（会触发 su 授权框）。 */
    public static boolean available() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            long deadline = System.currentTimeMillis() + 15000;
            StringBuilder sb = new StringBuilder();
            while (System.currentTimeMillis() < deadline) {
                if (r.ready()) {
                    String line = r.readLine();
                    if (line == null) break;
                    sb.append(line).append('\n');
                } else {
                    if (!p.isAlive() && !r.ready()) break;
                    Thread.sleep(20);
                }
            }
            return sb.toString().contains("uid=0");
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void ensureStarted() throws IOException {
        if (proc != null && proc.isAlive()) return;
        String[][] variants = {
                {"su"},
                {"su", "-c", "sh"},
                {"su", "-s", "/system/bin/sh"}
        };
        for (String[] v : variants) {
            Process p = null;
            try {
                p = new ProcessBuilder(v).redirectErrorStream(true).start();
                OutputStream o = p.getOutputStream();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()), 1);
                o.write("echo __probe_ok__\n".getBytes("UTF-8"));
                o.flush();
                long deadline = System.currentTimeMillis() + 15000;
                boolean ok = false;
                while (System.currentTimeMillis() < deadline) {
                    if (r.ready()) {
                        String line = r.readLine();
                        if (line == null) break;
                        if (line.indexOf("__probe_ok__") >= 0) {
                            ok = true;
                            break;
                        }
                    } else {
                        if (!p.isAlive()) break;
                        Thread.sleep(15);
                    }
                }
                if (ok) {
                    proc = p;
                    out = o;
                    in = r;
                    return;
                }
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            } catch (Throwable t) {
                if (p != null) {
                    try {
                        p.destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        throw new IOException("无法启动 root shell（设备未 root 或未授权）");
    }

    /** 执行一条命令并返回 stdout 文本。 */
    public synchronized String run(String cmd, int timeoutMs) throws IOException {
        ensureStarted();
        int id = ++seq;
        String marker = "__fy_done_" + id + "__";
        try {
            out.write((cmd + "\n").getBytes("UTF-8"));
            out.write(("echo " + marker + "\n").getBytes("UTF-8"));
            out.flush();
        } catch (IOException e) {
            close();
            throw e;
        }
        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (in.ready()) {
                String line = in.readLine();
                if (line == null) {
                    close();
                    throw new IOException("root shell 已退出");
                }
                if (line.indexOf(marker) >= 0) return sb.toString();
                sb.append(line).append('\n');
            } else {
                try {
                    Thread.sleep(8);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw new IOException("root 命令超时: " + cmd);
    }

    /** 用于启动长时间运行的后台进程，不等待输出。 */
    public synchronized Process exec(String cmd) throws IOException {
        return new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
    }

    public synchronized void close() {
        try {
            if (proc != null) proc.destroy();
        } catch (Throwable ignored) {
        }
        proc = null;
        out = null;
        in = null;
    }
}
