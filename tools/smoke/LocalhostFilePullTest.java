import com.vanta.remote.net.Link;
import com.vanta.remote.net.Proto;

import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 反向拉文件测试：对「探针版被控端」（AgentHostSim）验证
 * 目录列表 + 文件下载 + 分块完整性。
 *
 * 用法：java -cp out LocalhostFilePullTest <host> <port> [pin]
 */
public final class LocalhostFilePullTest {

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9200;
        String pin = args.length > 2 ? args[2] : "";

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        Link link = new Link(s);

        Link.W hello = new Link.W();
        hello.i(Proto.VERSION).utf("file-pull-test").utf(pin);
        link.send(Proto.T_HELLO, hello.toByteArray());
        Link.Frame f = link.read();
        if (f.type != Proto.T_HELLO_RESP) throw new Exception("握手失败: " + Proto.typeName(f.type));
        int st = new Link.R(f.data).i();
        if (st != Proto.ST_OK) throw new Exception("握手状态 " + Proto.statusName(st));

        // 1) 列入口目录
        link.send(Proto.T_FILE_LIST_REQ, new Link.W().utf("").toByteArray());
        List<String> names = new ArrayList<String>();
        String pickedPath = null;
        long pickedSize = -1;
        String listed = null;
        while (listed == null) {
            Link.Frame fr = link.read();
            if (fr.type == Proto.T_LOG) continue;
            if (fr.type != Proto.T_FILE_LIST_RESP) throw new Exception("期望列表，收到 " + Proto.typeName(fr.type));
            Link.R r = new Link.R(fr.data);
            String path = r.utf();
            int n = r.i();
            for (int i = 0; i < n; i++) {
                String name = r.utf();
                long size = r.l();
                boolean dir = (r.i() & 1) != 0;
                names.add((dir ? "[D] " : "[F] ") + name + (dir ? "" : "  " + size + "B"));
                if (!dir && size > 0 && pickedPath == null) {
                    pickedPath = path.endsWith("/") ? path + name : path + "/" + name;
                    pickedSize = size;
                }
            }
            listed = path;
        }
        System.out.println("[1] 入口目录: " + listed + " 共 " + names.size() + " 项");
        for (String n : names.subList(0, Math.min(6, names.size()))) System.out.println("      " + n);

        // 2) 深一层：/sdcard
        link.send(Proto.T_FILE_LIST_REQ, new Link.W().utf("/sdcard").toByteArray());
        String fileToPull = null;
        long fileSize = -1;
        while (true) {
            Link.Frame fr = link.read();
            if (fr.type == Proto.T_LOG) continue;
            if (fr.type != Proto.T_FILE_LIST_RESP) continue;
            Link.R r = new Link.R(fr.data);
            String path = r.utf();
            int n = r.i();
            List<String> rows = new ArrayList<String>();
            for (int i = 0; i < n; i++) {
                String name = r.utf();
                long size = r.l();
                boolean dir = (r.i() & 1) != 0;
                rows.add((dir ? "[D] " : "[F] ") + name + (dir ? "" : "  " + size + "B"));
                if (!dir && size > 0 && fileToPull == null) {
                    fileToPull = "/sdcard/" + name;
                    fileSize = size;
                }
            }
            System.out.println("[2] /sdcard 共 " + rows.size() + " 项");
            for (String r2 : rows.subList(0, Math.min(8, rows.size()))) System.out.println("      " + r2);
            break;
        }

        if (fileToPull == null) {
            System.out.println("[FAIL] /sdcard 下没找到可下载的文件");
            System.exit(1);
        }

        // 3) 下载
        System.out.println("[3] 下载 " + fileToPull + " (" + fileSize + "B)");
        link.send(Proto.T_FILE_PULL_REQ, new Link.W().utf(fileToPull).toByteArray());
        FileOutputStream out = null;
        long got = 0;
        long t0 = System.currentTimeMillis();
        String gotName = null;
        boolean done = false;
        String error = null;
        while (!done) {
            Link.Frame fr = link.read();
            switch (fr.type) {
                case Proto.T_FILE_PULL_BEGIN: {
                    Link.R r = new Link.R(fr.data);
                    gotName = r.utf();
                    long size = r.l();
                    out = new FileOutputStream("out/pull-" + gotName);
                    System.out.println("      开始接收 " + gotName + " (" + size + "B)");
                    break;
                }
                case Proto.T_FILE_PULL_CHUNK: {
                    if (out != null) out.write(fr.data);
                    got += fr.data.length;
                    break;
                }
                case Proto.T_FILE_PULL_END:
                    done = true;
                    break;
                case Proto.T_FILE_PULL_ERR:
                    error = new Link.R(fr.data).utf();
                    done = true;
                    break;
                case Proto.T_LOG:
                    break;
                default:
                    break;
            }
        }
        if (out != null) out.close();
        long dt = Math.max(1, System.currentTimeMillis() - t0);

        if (error != null) {
            System.out.println("[FAIL] 下载失败: " + error);
            System.exit(1);
        }
        boolean sizeOk = got == fileSize;
        System.out.println("[4] 收到 " + got + "B / 期望 " + fileSize + "B，用时 " + dt + "ms ("
                + (got / 1024 / Math.max(1, dt / 1000)) + " KB/s)");
        System.out.println("[5] 文件已存到 out/pull-" + gotName + "，MD5 = " + md5("out/pull-" + gotName));
        System.out.println((sizeOk ? "[PASS] 反向拉文件成功" : "[FAIL] 大小不一致"));
        s.close();
        System.exit(sizeOk ? 0 : 1);
    }

    private static String md5(String path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] buf = new byte[8192];
        java.io.FileInputStream in = new java.io.FileInputStream(path);
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
