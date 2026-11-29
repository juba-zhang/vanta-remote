package com.vanta.remote.host;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * 接收控制端推送过来的文件。
 *
 * 落盘位置：应用外部私有目录下的 Download 子目录，例如
 *   /sdcard/Android/data/com.vanta.remote/files/Download/<文件名>
 * 这个位置不需要任何存储权限，文件管理器里也能看到。
 */
public final class FileReceiver {

    public interface Log {
        void log(String msg);
    }

    private final Context ctx;
    private final Log log;

    private FileOutputStream out;
    private File target;
    private String name;
    private long size;
    private long written;
    private long lastReport;

    public FileReceiver(Context ctx, Log log) {
        this.ctx = ctx.getApplicationContext();
        this.log = log;
    }

    public String currentName() {
        return name;
    }

    public static File dir(Context ctx) {
        File base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) {
            base = new File(ctx.getFilesDir(), "Download");
        }
        if (!base.exists()) base.mkdirs();
        return base;
    }

    public synchronized boolean begin(String fileName, long totalSize) {
        closeQuietly();
        try {
            File d = dir(ctx);
            name = sanitize(fileName);
            target = unique(d, name);
            out = new FileOutputStream(target);
            size = totalSize;
            written = 0;
            lastReport = 0;
            log.log("接收文件: " + target.getName() + " (" + (size / 1024) + " KB)");
            return true;
        } catch (Throwable t) {
            log.log("接收文件失败: " + t);
            return false;
        }
    }

    public synchronized void chunk(byte[] data) {
        if (out == null) return;
        try {
            out.write(data);
            written += data.length;
            long pct = size > 0 ? (written * 100 / size) : 0;
            if (pct >= lastReport + 10 && pct < 100) {
                lastReport = pct;
                log.log("接收进度 " + pct + "%");
            }
        } catch (Throwable t) {
            log.log("写入文件失败: " + t);
            closeQuietly();
        }
    }

    public synchronized void end() {
        if (out == null) return;
        try {
            out.flush();
            out.close();
        } catch (Throwable ignored) {
        }
        out = null;
        log.log("文件已保存: " + (target == null ? "?" : target.getAbsolutePath())
                + " (" + (written / 1024) + " KB)");
        // 记录到「最近接收的文件」（仅在接收完整时）
        try {
            if (target != null && (size <= 0 || written >= size)) {
                com.vanta.remote.util.FileHistory.add(ctx, target.getName(),
                        target.getAbsolutePath(), written);
            }
        } catch (Throwable ignored) {
        }
        name = null;
        size = 0;
        written = 0;
    }

    public synchronized void abort() {
        closeQuietly();
        if (target != null && target.exists()) {
            target.delete();
            log.log("已取消接收: " + target.getName());
        }
    }

    private void closeQuietly() {
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
            out = null;
        }
    }

    /** 去掉路径分隔符等危险字符，避免写到目录外。 */
    private static String sanitize(String n) {
        if (n == null || n.length() == 0) return "vanta_file";
        String s = n.replace('\\', '_').replace('/', '_').replace("..", "_");
        if (s.length() > 120) {
            String ext = "";
            int dot = s.lastIndexOf('.');
            if (dot > 0 && s.length() - dot <= 10) ext = s.substring(dot);
            s = s.substring(0, 110) + ext;
        }
        return s;
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File c = new File(dir, base + "(" + i + ")" + ext);
            if (!c.exists()) return c;
        }
        return new File(dir, System.currentTimeMillis() + "_" + name);
    }
}
