package com.vanta.remote.test;

import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * 验证「App 用自己 APK 的 dex 通过 app_process 拉起注入器」这条链路。
 *
 * 与 Injector.start() 构造的命令完全一致，只是把 su 换成直接执行（本进程已是 root）。
 *
 * 用法：app_process /system/bin com.vanta.remote.test.InjectorLaunchTest <apk路径>
 */
public final class InjectorLaunchTest {

    public static void main(String[] args) {
        try {
            String apk = args.length > 0 ? args[0] : "unknown";
            ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            ss.setSoTimeout(25000);
            int port = ss.getLocalPort();
            String cmd = "CLASSPATH=" + apk
                    + " exec app_process /system/bin com.vanta.remote.root.InjectorMain " + port;
            System.out.println("[test] apk=" + apk);
            System.out.println("[test] cmd=" + cmd);

            long t0 = System.currentTimeMillis();
            Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", cmd});
            drain(p);

            Socket s = ss.accept();
            long dt = System.currentTimeMillis() - t0;
            System.out.println("[test] injector connected in " + dt + "ms");
            Link link = new Link(s);
            link.setTimeout(8000);
            Link.Frame hello = link.read();
            System.out.println("[test] injector hello type=" + Proto.typeName(hello.type));

            // 点一下屏幕中心，随后抬起
            int w = 800;
            int h = 400;
            Link.W down = new Link.W();
            down.i(1).i(0).f(w).f(h);
            link.send(Proto.T_TOUCH, down.toByteArray());
            Thread.sleep(120);
            Link.W up = new Link.W();
            up.i(0);
            link.send(Proto.T_TOUCH, up.toByteArray());
            Thread.sleep(300);

            // 再发一个 HOME 键
            Link.W kd = new Link.W();
            kd.i(3).i(0);
            link.send(Proto.T_KEY, kd.toByteArray());
            Link.W ku = new Link.W();
            ku.i(3).i(1);
            link.send(Proto.T_KEY, ku.toByteArray());
            Thread.sleep(300);

            System.out.println("[test] touch+key sent via app_process injector");
            link.send(Proto.T_BYE, new byte[0]);
            Thread.sleep(200);
            link.close();
            System.out.println("[test] RESULT OK");
            System.exit(0);
        } catch (Throwable t) {
            System.out.println("[test] RESULT FAIL " + t);
            t.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private static void drain(final Process p) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), "UTF-8"));
                    String line;
                    while ((line = r.readLine()) != null) {
                        System.out.println("[test][injector-err] " + line);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }
}
