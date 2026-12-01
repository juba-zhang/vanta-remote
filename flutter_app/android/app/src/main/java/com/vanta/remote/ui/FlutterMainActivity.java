package com.vanta.remote.ui;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;

import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;

import java.util.Map;

/**
 * Flutter UI 外壳：界面在 Flutter（iOS 风格），真正的远控/被控/账号仍走现有 Java Activity。
 */
public final class FlutterMainActivity extends FlutterActivity {
    private static final String CHANNEL = "vanta/native";

    @Override
    public void configureFlutterEngine(@NonNull FlutterEngine flutterEngine) {
        super.configureFlutterEngine(flutterEngine);
        new MethodChannel(flutterEngine.getDartExecutor().getBinaryMessenger(), CHANNEL)
            .setMethodCallHandler((call, result) -> {
                try {
                    switch (call.method) {
                        case "openController": {
                            Intent i = new Intent(this, ControllerActivity.class);
                            Map<?, ?> args = call.arguments() instanceof Map ? (Map<?, ?>) call.arguments() : null;
                            if (args != null) {
                                String host = str(args.get("host"));
                                String pin = str(args.get("pin"));
                                int port = num(args.get("port"), 8899);
                                boolean relay = bool(args.get("relay"));
                                if (!host.isEmpty()) {
                                    i.putExtra("prefill", !bool(args.get("auto")));
                                    i.putExtra("relay_host", host);
                                    i.putExtra("relay_port", port);
                                    i.putExtra("device_code", str(args.get("deviceCode")));
                                    i.putExtra("pin", pin);
                                    i.putExtra("relay_tls", bool(args.get("tls")));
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
                        default:
                            result.notImplemented();
                    }
                } catch (Throwable t) {
                    result.error("native", t.getMessage(), null);
                }
            });
    }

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