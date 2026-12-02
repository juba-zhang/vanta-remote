package com.vanta.remote.ui;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.NonNull;

import com.vanta.remote.host.HostService;
import com.vanta.remote.net.AccountClient;
import com.vanta.remote.util.AccountStore;

import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Flutter UI 外壳：界面在 Flutter（iOS 风格），真正的远控/被控/账号仍走现有 Java Activity。
 *
 * 通道 vanta/native 支持的方法：
 *   openController / openHost / openAccount / openLegacyHome
 *   getStatus  -> {loggedIn, username, uid, deviceId, hostRunning, verifyCode, devices[]}
 *   toggleHost {enable} -> {running, verifyCode}
 *   refreshVerifyCode   -> "123456"
 */
public final class FlutterMainActivity extends FlutterActivity {
    private static final String CHANNEL = "vanta/native";
    private static final Random RANDOM = new Random();

    @Override
    public void configureFlutterEngine(@NonNull FlutterEngine flutterEngine) {
        super.configureFlutterEngine(flutterEngine);
        new MethodChannel(flutterEngine.getDartExecutor().getBinaryMessenger(), CHANNEL)
            .setMethodCallHandler((call, result) -> {
                try {
                    Map<?, ?> args = call.arguments() instanceof Map ? (Map<?, ?>) call.arguments() : null;
                    switch (call.method) {
                        case "openController": {
                            Intent i = new Intent(this, ControllerActivity.class);
                            if (args != null) {
                                String host = str(args.get("relayHost"));
                                if (host.isEmpty()) {
                                    host = str(args.get("host"));
                                }
                                String deviceId = str(args.get("deviceId"));
                                if (deviceId.isEmpty()) {
                                    deviceId = str(args.get("deviceCode"));
                                }
                                String pin = str(args.get("pin"));
                                int port = num(args.get("relayPort"), 9000);
                                if (args.get("relayPort") == null) {
                                    port = num(args.get("port"), 8899);
                                }
                                if (!host.isEmpty() || !deviceId.isEmpty()) {
                                    i.putExtra("prefill", false);
                                    i.putExtra("relay_host", host);
                                    i.putExtra("relay_port", port);
                                    i.putExtra("device_code", deviceId);
                                    i.putExtra("pin", pin);
                                    i.putExtra("relay_tls", args.get("relay_tls") == null ? true : bool(args.get("relay_tls")));
                                }
                            }
                            startActivity(i);
                            result.success(true);
                            break;
                        }
                        case "openHost":
                            startActivity(new Intent(this, HostActivity.class));
                            result.success(true);
                            break;
                        case "openAccount":
                            startActivity(new Intent(this, AccountActivity.class));
                            result.success(true);
                            break;
                        case "openLegacyHome":
                            startActivity(new Intent(this, MainActivity.class));
                            result.success(true);
                            break;
                        case "getStatus":
                            result.success(statusMap());
                            break;
                        case "toggleHost": {
                            boolean enable = args != null && bool(args.get("enable"));
                            if (enable) {
                                startHostService();
                            } else {
                                stopHostService();
                            }
                            result.success(hostMap(enable));
                            break;
                        }
                        case "refreshVerifyCode":
                            result.success(rotateVerifyCode());
                            break;
                        default:
                            result.notImplemented();
                    }
                } catch (Throwable t) {
                    result.error("native", t.getMessage(), null);
                }
            });
    }

    /* ------------------------------ 状态 ------------------------------ */

    private Map<String, Object> statusMap() {
        AccountStore.Snapshot s = AccountStore.load(this);
        Map<String, Object> m = new HashMap<>();
        m.put("loggedIn", s.loggedIn());
        m.put("username", s.username);
        m.put("uid", s.uid);
        m.put("deviceId", s.deviceId == null || s.deviceId.isEmpty() ? "—" : s.deviceId);
        m.put("hostRunning", HostService.isRunning());
        m.put("verifyCode", s.verifyCode == null || s.verifyCode.isEmpty() ? "------" : s.verifyCode);
        m.put("devices", fetchDevices(s.token));
        return m;
    }

    /** 云端设备列表；网络调用放到后台线程，最多等 2.5 秒，超时返回已取到的部分。 */
    private List<Map<String, Object>> fetchDevices(String token) {
        final List<Map<String, Object>> out = java.util.Collections.synchronizedList(new ArrayList<>());
        if (token == null || token.isEmpty()) {
            return out;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    for (AccountClient.Device d : AccountClient.devices(token)) {
                        Map<String, Object> row = new HashMap<>();
                        row.put("device_id", d.deviceId);
                        row.put("name", d.name);
                        row.put("os", d.os);
                        row.put("online", d.online);
                        row.put("verify_code", d.verifyCode);
                        out.add(row);
                    }
                } catch (Throwable ignored) {
                    // 离线/超时：返回空列表，界面显示引导文案
                } finally {
                    latch.countDown();
                }
            }
        }, "vanta-flutter-devices");
        t.setDaemon(true);
        t.start();
        try {
            latch.await(2500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out;
    }

    /* ------------------------------ 被控服务 ------------------------------ */

    private void startHostService() {
        AccountStore.Snapshot s = AccountStore.load(this);
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_START);
        if (s.verifyCode != null && s.verifyCode.length() > 0) {
            i.putExtra(HostService.EXTRA_PIN, s.verifyCode);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(i);
        } else {
            startService(i);
        }
    }

    private void stopHostService() {
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_STOP);
        startService(i);
    }

    /** 启动是异步的，先按用户意图回报，下一次 getStatus 再回真实状态。 */
    private Map<String, Object> hostMap(boolean enable) {
        AccountStore.Snapshot s = AccountStore.load(this);
        Map<String, Object> m = new HashMap<>();
        m.put("running", enable);
        m.put("verifyCode", s.verifyCode == null ? "" : s.verifyCode);
        return m;
    }

    /** 被控服务在跑时验证码由云端下发；没在跑就本地滚一个 6 位码。 */
    private String rotateVerifyCode() {
        AccountStore.Snapshot s = AccountStore.load(this);
        if (HostService.isRunning() && s.verifyCode != null && s.verifyCode.length() > 0) {
            return s.verifyCode;
        }
        String code = String.format(Locale.US, "%06d", 100000 + RANDOM.nextInt(900000));
        AccountStore.saveVerifyCode(this, code);
        return code;
    }

    /* ------------------------------ 类型转换 ------------------------------ */

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static int num(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean bool(Object o) {
        if (o instanceof Boolean) return (Boolean) o;
        return "true".equals(String.valueOf(o));
    }
}
