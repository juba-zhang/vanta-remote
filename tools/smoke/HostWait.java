import com.vanta.remote.net.RelayClient;

import java.net.Socket;

/**
 * 最小被控端：连中继登记后静默等待，用于判断「中继发 PING 写失败」是服务端问题还是
 * Android/Conscrypt 客户端的问题。
 *
 * 用法：java -cp out HostWait <中继host> <port> <设备码> <PIN> [tls] [等待秒数]
 */
public final class HostWait {

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9000;
        String device = args.length > 2 ? args[2] : "111222";
        String pin = args.length > 3 ? args[3] : "123456";
        boolean tls = args.length > 4 && "tls".equalsIgnoreCase(args[4]);
        int seconds = args.length > 5 ? Integer.parseInt(args[5]) : 30;

        RelayClient.Opened o = RelayClient.open(host, port, tls, null, 10000);
        System.out.println("[host] connected, fp=" + o.fingerprint);
        Socket s = o.socket;
        RelayClient.pair(s, "host", device, pin, "HostWait", 10000);
        System.out.println("[host] registered, waiting " + seconds + "s …");
        try {
            RelayClient.awaitPair(s, 0);
            System.out.println("[host] PAIRED");
        } catch (Exception e) {
            System.out.println("[host] awaitPair 失败: " + e);
        }
        Thread.sleep(seconds * 1000L);
        System.out.println("[host] done");
        s.close();
    }
}
