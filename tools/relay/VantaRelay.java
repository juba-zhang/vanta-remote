import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VANTA · 公网中继服务器（单文件、零依赖、纯 JDK 运行）。
 *
 * 作用：让两台不在同一局域网的手机配对。被控端主动向中继登记（设备码 + PIN），
 * 控制端用同样的设备码 + PIN 连进来，中继把两端字节流盲转发；业务协议本身不经中继改写。
 *
 * 用法：
 *   javac -source 8 -target 8 -d out tools/relay/VantaRelay.java
 *   java -jar vanta-relay.jar --port 9000 --tls-auto
 *   java -jar vanta-relay.jar --port 9000 --tls /etc/vanta/relay.p12 --pass vanta123
 *   java -jar vanta-relay.jar --port 9000            # 明文，仅建议内网/VPN
 *
 * 参数：
 *   --port N            监听端口，默认 9000
 *   --tls FILE          TLS 证书库（PKCS12/JKS）
 *   --pass P            证书库口令，默认 vanta123
 *   --tls-auto          证书库不存在时用 keytool 自动生成自签证书（默认 relay.p12）
 *   --host-ttl SEC      被控端登记后无人接入的超时秒数，默认 1800
 *   --max-fail N        同一设备码允许的 PIN 错误次数，默认 10
 *   --max-hosts N       同时托管的被控端上限，默认 64（多设备并发）
 *   --one-time          一次性设备码：配对成功后该码作废（默认开启）
 *   --reuse             允许同一设备码重复使用（关闭一次性）
 *   --used-ttl SEC      作废设备码的保留秒数，期内不可复用，默认 3600
 *   --allow-list        允许 FYR1 list 查询在线设备码（默认关闭，防泄露）
 *
 * 线协议（TLS 之上，一行一条）：
 *   客户端 -> 中继 : FYR1 <host|ctrl> <设备码> <PIN> <客户端名>
 *   查询在线设备   : FYR1 list - - <客户端名>        （需 --allow-list）
 *   中继 -> host   : OK
 *   中继 -> 双方   : PAIRED <对端地址>
 *   查询结果       : LIST <n> 换行后 n 行 "设备码<TAB>名称<TAB>空闲秒数"
 *   之后           : 双向原样转发字节流
 *   出错           : ERR <code> <说明>
 *
 * 线程模型（关键设计）：
 *   - 被控端线程只做「登记 + 等配对」，配对成功后把 socket 归属权移交给控制端线程，
 *     自己直接返回且不再关闭 socket；
 *   - 控制端线程是唯一负责写 PAIRED、搬字节、最后关闭两端 socket 的人。
 *   这样避免「两线程抢着读写同一 socket」以及「谁先关」的竞态。
 */
public final class VantaRelay {

    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss");

    /* ---------------- 参数 ---------------- */
    private static int port = 9000;
    private static String tlsStore = null;
    private static String storePass = "vanta123";
    private static boolean tlsAuto = false;
    private static int hostTtlSec = 1800;
    private static int maxFail = 10;
    private static int maxHosts = 64;
    private static boolean oneTime = true;
    private static int usedTtlSec = 3600;
    private static boolean allowList = false;

    /* ---------------- 登记表 ---------------- */
    private static final class HostEntry {
        Socket socket;
        InputStream in;
        OutputStream out;
        String device;
        String pin;
        String name;
        String remote;
        long registeredAt;
        int failures;

        /** 配对完成：控制端线程已接管 */
        volatile boolean paired;
        /** socket 归属已移交，被控端线程的收尾逻辑不得关闭它 */
        volatile boolean ownedByController;
    }

    /** 多设备：设备码 -> 登记。key 就是设备码，天然支持多台被控端同时在线。 */
    private static final Map<String, HostEntry> HOSTS = new HashMap<String, HostEntry>();
    /** 一次性设备码：作废的设备码 -> 作废时间戳（到点回收，可再次使用）。 */
    private static final Map<String, Long> USED = new HashMap<String, Long>();
    private static final Object LOCK = new Object();

    public static void main(String[] args) throws Exception {
        parseArgs(args);
        ServerSocket server = createServer();
        log("VANTA 中继已启动，监听 " + port + (tlsStore != null ? "（TLS）" : "（明文）"));
        log("两端必须填同样的设备码与 PIN；本服务只做字节转发，不解析业务协议");
        log("模式：" + (oneTime ? "一次性设备码（配对成功即作废，有效期 " + usedTtlSec + "s）"
                : "设备码可复用") + "，多设备上限 " + maxHosts
                + (allowList ? "，允许 list 查询" : ""));
        startTtlReaper();

        while (true) {
            final Socket socket;
            try {
                socket = server.accept();
            } catch (IOException e) {
                log("accept 失败: " + e.getMessage());
                continue;
            }
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    handle(socket);
                }
            }, "fy-relay-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void parseArgs(String[] args) {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            try {
                if ("--port".equals(a)) port = Integer.parseInt(args[++i]);
                else if ("--tls".equals(a)) tlsStore = args[++i];
                else if ("--pass".equals(a)) storePass = args[++i];
                else if ("--tls-auto".equals(a)) tlsAuto = true;
                else if ("--host-ttl".equals(a)) hostTtlSec = Integer.parseInt(args[++i]);
                else if ("--max-fail".equals(a)) maxFail = Integer.parseInt(args[++i]);
                else if ("--max-hosts".equals(a)) maxHosts = Math.max(1, Integer.parseInt(args[++i]));
                else if ("--one-time".equals(a)) oneTime = true;
                else if ("--reuse".equals(a)) oneTime = false;
                else if ("--used-ttl".equals(a)) usedTtlSec = Math.max(10, Integer.parseInt(args[++i]));
                else if ("--allow-list".equals(a)) allowList = true;
                else if ("--help".equals(a) || "-h".equals(a)) {
                    System.out.println("用法: java -jar vanta-relay.jar --port 9000"
                            + " [--tls relay.p12 --pass xxx | --tls-auto]"
                            + " [--one-time|--reuse] [--max-hosts 64] [--used-ttl 3600] [--allow-list]");
                    System.exit(0);
                }
            } catch (Exception e) {
                System.err.println("参数解析失败: " + a);
                System.exit(2);
            }
        }
        if (tlsAuto && tlsStore == null) tlsStore = "relay.p12";
    }

    /* ---------------- 监听 & TLS ---------------- */

    private static ServerSocket createServer() throws Exception {
        if (tlsStore == null) {
            log("注意：当前为明文中继。跨公网请务必启用 --tls（或改用 VPN 组网）");
            return new ServerSocket(port);
        }
        File f = new File(tlsStore);
        if (!f.exists()) {
            if (!tlsAuto) {
                throw new IllegalStateException("证书库不存在: " + tlsStore + "（加 --tls-auto 可自动生成）");
            }
            generateKeystore(f);
        }
        KeyStore ks = KeyStore.getInstance(guessStoreType(tlsStore));
        FileInputStream in = new FileInputStream(f);
        ks.load(in, storePass.toCharArray());
        in.close();

        Certificate cert = firstCertificate(ks);
        if (cert != null) {
            log("服务端证书 SHA-256: " + sha256(cert.getEncoded()));
            log("首次连接时手机端会显示同一串指纹，核对一致即可防中间人");
        }

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, storePass.toCharArray());
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        javax.net.ssl.SSLServerSocketFactory factory = ctx.getServerSocketFactory();
        ServerSocket raw = factory.createServerSocket(port);
        if (raw instanceof SSLServerSocket) {
            // 只用 TLSv1.2：实测 TLS1.3 的 post-handshake 票证在与部分 Android CLIENT 组合时
            // 会干扰静默期的读写，TLS1.2 更稳。
            ((SSLServerSocket) raw).setEnabledProtocols(new String[]{"TLSv1.2"});
        }
        return raw;
    }

    private static String guessStoreType(String path) {
        return path.toLowerCase().endsWith(".jks") ? "JKS" : "PKCS12";
    }

    private static Certificate firstCertificate(KeyStore ks) {
        try {
            for (String alias : java.util.Collections.list(ks.aliases())) {
                Certificate c = ks.getCertificate(alias);
                if (c instanceof X509Certificate) return c;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static void generateKeystore(File f) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        log("证书库不存在，用 keytool 生成自签证书: " + f.getAbsolutePath());
        List<String> cmd = new ArrayList<String>();
        cmd.add("keytool");
        cmd.add("-genkeypair");
        cmd.add("-keystore");
        cmd.add(f.getAbsolutePath());
        cmd.add("-storetype");
        cmd.add("PKCS12");
        cmd.add("-alias");
        cmd.add("vanta");
        cmd.add("-keyalg");
        cmd.add("RSA");
        cmd.add("-keysize");
        cmd.add("2048");
        cmd.add("-validity");
        cmd.add("3650");
        cmd.add("-storepass");
        cmd.add(storePass);
        cmd.add("-keypass");
        cmd.add(storePass);
        cmd.add("-dname");
        cmd.add("CN=vanta-relay");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        byte[] buf = new byte[4096];
        while (p.getInputStream().read(buf) > 0) {
            // 丢弃 keytool 输出
        }
        if (p.waitFor() != 0) throw new IllegalStateException("keytool 生成证书失败");
        log("证书已生成（口令 " + storePass + "）");
    }

    /* ---------------- 连接处理 ---------------- */

    private static void handle(Socket socket) {
        String remote = String.valueOf(socket.getRemoteSocketAddress());
        boolean handOff = false;
        try {
            socket.setTcpNoDelay(true);
            if (socket instanceof SSLSocket) {
                ((SSLSocket) socket).startHandshake();
            }
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            String line = readLine(in, 600);
            if (line == null) return;
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 5 || !"FYR1".equals(parts[0])) {
                writeLine(out, "ERR proto 不支持的握手");
                return;
            }
            String role = parts[1];
            String device = parts[2];
            String pin = parts[3];
            String name = parts[4];

            if ("list".equals(role)) {
                handleList(socket, out, name);
                return;
            }
            if (!"host".equals(role) && !"ctrl".equals(role)) {
                writeLine(out, "ERR role 角色必须是 host 或 ctrl");
                return;
            }
            if (device.length() < 4 || device.length() > 32) {
                writeLine(out, "ERR device 设备码长度需 4-32");
                return;
            }
            if (pin.length() == 0) {
                writeLine(out, "ERR pin 必须提供 PIN");
                return;
            }

            if ("host".equals(role)) {
                handOff = handleHost(socket, in, out, device, pin, name, remote);
            } else {
                handleController(socket, in, out, device, pin, remote);
                handOff = true; // 控制端线程自己收尾
            }
        } catch (Throwable t) {
            log("连接异常(" + remote + "): " + t);
        } finally {
            if (!handOff) {
                closeQuietly(socket);
            }
        }
    }

    /** 在线设备查询：只回设备码/名称/空闲时长，不下发 PIN。 */
    private static void handleList(Socket socket, OutputStream out, String name) throws IOException {
        if (!allowList) {
            writeLine(out, "ERR nolist 该中继未开启设备列表查询（启动参数 --allow-list）");
            log("[list] 拒绝来自 " + socket.getRemoteSocketAddress() + " 的查询：未开启 --allow-list");
            return;
        }
        List<String> rows = new ArrayList<String>();
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            for (Map.Entry<String, HostEntry> en : HOSTS.entrySet()) {
                HostEntry h = en.getValue();
                if (h.paired) continue; // 已配对的会话不再出现在待连接列表
                long idle = Math.max(0, (now - h.registeredAt) / 1000L);
                rows.add(en.getKey() + "\t" + h.name + "\t" + idle);
            }
        }
        writeLine(out, "LIST " + rows.size());
        for (String r : rows) {
            writeLine(out, r);
        }
        log("[list] " + name + " 查询在线设备，返回 " + rows.size() + " 条");
    }

    /** @return true 表示 socket 已移交控制端线程，本线程不得再关闭它 */
    private static boolean handleHost(Socket socket, InputStream in, OutputStream out,
                                      String device, String pin, String name, String remote) throws Exception {
        if (oneTime) {
            synchronized (LOCK) {
                Long usedAt = USED.get(device);
                if (usedAt != null && System.currentTimeMillis() - usedAt < usedTtlSec * 1000L) {
                    writeLine(out, "ERR used 该设备码已被使用过，请换一个新码（一次性设备码模式）");
                    log("[host] 拒绝 " + device + "：设备码已作废（一次性）");
                    return false;
                }
            }
        }

        HostEntry e = new HostEntry();
        e.socket = socket;
        e.in = in;
        e.out = out;
        e.device = device;
        e.pin = pin;
        e.name = name;
        e.remote = remote;
        e.registeredAt = System.currentTimeMillis();

        synchronized (LOCK) {
            int active = 0;
            for (HostEntry h : HOSTS.values()) {
                if (!h.ownedByController) active++;
            }
            if (active >= maxHosts) {
                writeLine(out, "ERR full 中继同时托管数已达上限 " + maxHosts);
                log("[host] 拒绝 " + device + "：托管数已满 " + maxHosts);
                return false;
            }
            HostEntry old = HOSTS.get(device);
            if (old != null) {
                try {
                    if (!old.paired) writeLine(old.out, "ERR replaced 同一设备码有新连接，本连接已断开");
                } catch (Throwable ignored) {
                }
                if (!old.ownedByController) closeQuietly(old.socket);
            }
            HOSTS.put(device, e);
        }
        writeLine(out, "OK");
        log("[host] " + device + " 登记成功，来自 " + remote + "（" + name + "），当前在线 "
                + hostCount() + " 台");

        long deadline = hostTtlSec > 0 ? System.currentTimeMillis() + hostTtlSec * 1000L : Long.MAX_VALUE;
        synchronized (e) {
            while (!e.paired) {
                long wait = deadline - System.currentTimeMillis();
                if (wait <= 0) {
                    synchronized (LOCK) {
                        HostEntry cur = HOSTS.get(device);
                        if (cur == e) HOSTS.remove(device);
                    }
                    writeLine(out, "ERR timeout 等待控制端超时");
                    log("[host] " + device + " 等待超时，已移除登记");
                    return false;
                }
                e.wait(Math.min(wait, 5000));
            }
        }
        log("[host] " + device + " 已配对，socket 移交给控制端线程");
        return true;
    }

    private static void handleController(Socket socket, InputStream in, OutputStream out,
                                         String device, String pin, String remote) throws Exception {
        HostEntry host;
        synchronized (LOCK) {
            host = HOSTS.get(device);
        }
        if (host == null) {
            String hint = "";
            synchronized (LOCK) {
                if (USED.containsKey(device)) hint = "（该设备码已使用过，被控端会显示新码）";
            }
            writeLine(out, "ERR nohost 设备码 " + device + " 未登记" + hint);
            return;
        }
        if (host.paired || host.ownedByController) {
            writeLine(out, "ERR busy 该设备已有控制端在线，同一被控端一次只能被一台设备控制");
            log("[ctrl] 拒绝 " + remote + "：设备 " + device + " 已有控制端在线");
            return;
        }
        if (!host.pin.equals(pin)) {
            int fails;
            synchronized (LOCK) {
                host.failures++;
                fails = host.failures;
            }
            writeLine(out, "ERR badpin PIN 错误");
            log("[ctrl] " + device + " PIN 错误（第 " + fails + " 次），来自 " + remote);
            if (fails >= maxFail) {
                synchronized (LOCK) {
                    HostEntry cur = HOSTS.get(device);
                    if (cur == host) HOSTS.remove(device);
                }
                if (!host.ownedByController) {
                    try {
                        writeLine(host.out, "ERR badpin 控制端 PIN 连续错误 " + fails + " 次，登记已失效");
                    } catch (Throwable ignored) {
                    }
                    closeQuietly(host.socket);
                }
                log("[host] " + device + " 因 PIN 连续错误被下线");
            }
            return;
        }

        // 接管：先给被控端写 PAIRED，再给控制端写，保证「对端先知道配对成功」
        if (oneTime) {
            synchronized (LOCK) {
                USED.put(device, System.currentTimeMillis());
            }
            log("[relay] 设备码 " + device + " 已作废（一次性模式）");
        }
        host.ownedByController = true;
        synchronized (host) {
            writeLine(host.out, "PAIRED " + remote);
            writeLine(out, "PAIRED " + host.remote);
            host.paired = true;
            host.notifyAll();
        }
        log("[ctrl] " + remote + " 接入设备 " + device + "，开始转发");

        Thread up = pump(host.in, out, "h2c");
        try {
            // 注意：这一方向必须在本线程内阻塞执行，否则 try 块会立刻走到 finally，
            // 会话在配对几秒后就被拆掉。
            pipe(in, host.out, "c2h");
            up.join(3000);
        } finally {
            log("[ctrl] " + device + " 开始收尾（关闭两端）");
            synchronized (LOCK) {
                HostEntry cur = HOSTS.get(device);
                if (cur == host) HOSTS.remove(device);
            }
            closeQuietly(host.socket);
            closeQuietly(socket);
            log("[ctrl] " + device + " 会话结束，当前在线 " + hostCount() + " 台");
        }
    }

    private static Thread pump(final InputStream from, final OutputStream to, final String name) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                pipe(from, to, name);
            }
        }, "fy-pipe-" + name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void pipe(InputStream from, OutputStream to, String name) {
        log("[pipe] " + name + " 启动");
        byte[] buf = new byte[32 * 1024];
        long total = 0;
        try {
            int n;
            while ((n = from.read(buf)) > 0) {
                to.write(buf, 0, n);
                to.flush();
                total += n;
            }
            log("[pipe] " + name + " 对端 EOF，共转发 " + total + " 字节");
        } catch (Throwable t) {
            log("[pipe] " + name + " 异常: " + t + "（已转发 " + total + " 字节）");
        }
        try {
            to.close();
        } catch (Throwable ignored) {
        }
    }

    private static void startTtlReaper() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(15000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    long now = System.currentTimeMillis();
                    List<String> drop = new ArrayList<String>();
                    synchronized (LOCK) {
                        for (Map.Entry<String, HostEntry> e : HOSTS.entrySet()) {
                            HostEntry h = e.getValue();
                            if (!h.paired && hostTtlSec > 0 && now - h.registeredAt > hostTtlSec * 1000L) {
                                drop.add(e.getKey());
                            }
                        }
                        for (String d : drop) {
                            HostEntry h = HOSTS.remove(d);
                            if (h != null && !h.ownedByController) closeQuietly(h.socket);
                        }
                        // 回收过期的作废设备码
                        List<String> expired = new ArrayList<String>();
                        for (Map.Entry<String, Long> e : USED.entrySet()) {
                            if (now - e.getValue() > usedTtlSec * 1000L) expired.add(e.getKey());
                        }
                        for (String d : expired) {
                            USED.remove(d);
                        }
                    }
                    for (String d : drop) log("[reaper] " + d + " 登记超时清理");
                }
            }
        }, "fy-relay-ttl");
        t.setDaemon(true);
        t.start();
    }

    /** 当前托管的被控端数量（含已配对的会话）。 */
    private static int hostCount() {
        synchronized (LOCK) {
            return HOSTS.size();
        }
    }

    /* ---------------- 工具 ---------------- */

    private static String readLine(InputStream in, int maxLen) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < maxLen) {
            int c = in.read();
            if (c < 0) return sb.length() == 0 ? null : sb.toString();
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
        }
        return sb.toString();
    }

    private static void writeLine(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes("UTF-8"));
        out.flush();
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format("%02X", d[i]));
        }
        return sb.toString();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (Throwable ignored) {
        }
    }

    private static void log(String msg) {
        System.out.println("[" + TIME.format(new Date()) + "] " + msg);
        System.out.flush();
    }
}
