import com.vanta.remote.net.Proto;
import com.vanta.remote.net.RelayClient;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Random;

/**
 * 中继能力测试：多设备并发登记、一次性设备码、list 查询、忙占拒绝。
 *
 * 用法：java -cp out RelayFeaturesTest <中继host> <port> [tls]
 * 需要中继以一次性模式启动（默认）；设备码每次随机生成，可重复运行。
 */
public final class RelayFeaturesTest {

    private static String host = "127.0.0.1";
    private static int port = 9000;
    private static boolean tls = false;
    private static final Random RND = new Random(System.currentTimeMillis());

    public static void main(String[] args) throws Exception {
        host = args.length > 0 ? args[0] : host;
        port = args.length > 1 ? Integer.parseInt(args[1]) : port;
        tls = args.length > 2 && "tls".equalsIgnoreCase(args[2]);

        String codeA = code();
        String codeB = code();
        String codeC = code();

        int passed = 0;
        int failed = 0;

        // ---- 1. 多设备：两台被控端同时登记 ----
        Socket hostA = register(codeA);
        Socket hostB = register(codeB);
        boolean multi = hostA != null && hostB != null;
        passed += ok("多设备同时登记（" + codeA + " + " + codeB + "）", multi);
        failed += multi ? 0 : 1;

        // ---- 2. list 查询能看到两台 ----
        String list = listDevices();
        boolean listed = list.contains(codeA) && list.contains(codeB);
        passed += ok("list 查询返回两台设备", listed);
        failed += listed ? 0 : 1;
        System.out.println("        list: " + list.replace("\n", " | "));

        // ---- 3. 控制端连 codeB 成功；codeA 不受影响 ----
        Socket live = pairAsControllerKeepOpen(codeB);
        boolean paired = live != null;
        passed += ok("控制端配对 " + codeB, paired);
        failed += paired ? 0 : 1;

        boolean stillWaiting = listDevices().contains(codeA);
        passed += ok("配对后 " + codeA + " 仍在等待（多设备互不影响）", stillWaiting);
        failed += stillWaiting ? 0 : 1;

        // ---- 4. 忙占：codeB 已有控制端在线 ----
        String busy = pairError(codeB);
        boolean busyOk = busy != null && busy.contains("在线");
        passed += ok("同一被控端第二台控制端被拒（忙占）", busyOk);
        failed += busyOk ? 0 : 1;
        System.out.println("        拒绝原因: " + busy);

        // ---- 5. 结束会话后，一次性码 codeB 作废（控制端与被控端都不能再用） ----
        closeQuietly(live);
        Thread.sleep(600);
        String reused = pairError(codeB);
        boolean oneTimeOk = reused != null && reused.contains("使用过");
        passed += ok("一次性设备码 " + codeB + " 会话结束后控制端不可复用", oneTimeOk);
        failed += oneTimeOk ? 0 : 1;
        System.out.println("        拒绝原因: " + reused);

        String reReg = registerError(codeB);
        boolean hostRejected = reReg != null && reReg.contains("使用过");
        passed += ok("一次性设备码 " + codeB + " 被控端也不能再登记", hostRejected);
        failed += hostRejected ? 0 : 1;
        System.out.println("        拒绝原因: " + reReg);

        // ---- 6. 换新码后能再次登记并配对 ----
        Socket hostC = register(codeC);
        boolean registered = hostC != null;
        passed += ok("新码 " + codeC + " 重新登记", registered);
        failed += registered ? 0 : 1;

        Socket liveC = pairAsControllerKeepOpen(codeC);
        boolean pairNew = liveC != null;
        passed += ok("新码 " + codeC + " 配对成功", pairNew);
        failed += pairNew ? 0 : 1;

        closeQuietly(liveC);
        closeQuietly(hostA);
        closeQuietly(hostB);
        closeQuietly(hostC);

        System.out.println();
        System.out.println(passed + " 通过 / " + failed + " 失败");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static String code() {
        return String.format("%06d", RND.nextInt(900000) + 100000);
    }

    private static Socket register(String device) {
        try {
            RelayClient.Opened o = RelayClient.open(host, port, tls, null, 8000);
            RelayClient.pair(o.socket, "host", device, "1234", "test-host", 8000);
            System.out.println("[host] " + device + " 已登记");
            return o.socket;
        } catch (Throwable t) {
            System.out.println("[host] " + device + " 登记失败: " + t.getMessage());
            return null;
        }
    }

    private static Socket pairAsControllerKeepOpen(String device) {
        try {
            RelayClient.Opened o = RelayClient.open(host, port, tls, null, 8000);
            RelayClient.pair(o.socket, "ctrl", device, "1234", "test-ctrl", 8000);
            System.out.println("[ctrl] " + device + " 配对成功");
            return o.socket;
        } catch (Throwable t) {
            System.out.println("[ctrl] " + device + " 配对失败: " + t.getMessage());
            return null;
        }
    }

    /** 以 host 角色登记，返回失败原因（成功返回 null）。 */
    private static String registerError(String device) {
        try {
            RelayClient.Opened o = RelayClient.open(host, port, tls, null, 8000);
            RelayClient.pair(o.socket, "host", device, "1234", "test-host", 8000);
            closeQuietly(o.socket);
            return null;
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    private static String pairError(String device) {        try {
            RelayClient.Opened o = RelayClient.open(host, port, tls, null, 8000);
            RelayClient.pair(o.socket, "ctrl", device, "1234", "test-ctrl", 8000);
            closeQuietly(o.socket);
            return null; // 居然成功了
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    /** 直接用裸协议发 FYR1 list，读回整段结果。 */
    private static String listDevices() {
        try {
            RelayClient.Opened o = RelayClient.open(host, port, tls, null, 8000);
            Socket s = o.socket;
            OutputStream out = s.getOutputStream();
            out.write("FYR1 list - - test-list\n".getBytes("UTF-8"));
            out.flush();
            InputStream in = s.getInputStream();
            String line = readLine(in);
            StringBuilder sb = new StringBuilder();
            if (line != null) sb.append(line.trim());
            if (line != null && line.startsWith("LIST")) {
                int n = Integer.parseInt(line.trim().split("\\s+")[1]);
                for (int i = 0; i < n; i++) {
                    String row = readLine(in);
                    if (row == null) break;
                    sb.append('\n').append(row.trim());
                }
            }
            s.close();
            return sb.toString();
        } catch (Throwable t) {
            return "list 失败: " + t.getMessage();
        }
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < 4096) {
            int c = in.read();
            if (c < 0) return sb.length() == 0 ? null : sb.toString();
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
        }
        return sb.toString();
    }

    private static int ok(String name, boolean pass) {
        System.out.println((pass ? "[PASS] " : "[FAIL] ") + name);
        return pass ? 1 : 0;
    }

    private static void closeQuietly(Socket s) {
        try {
            if (s != null) s.close();
        } catch (Throwable ignored) {
        }
    }
}
