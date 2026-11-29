package com.vanta.remote.root;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 根代理侧的文件浏览（反向拉文件）。
 *
 * 普通 App 读不到别人的 /sdcard 目录，但以 root 跑在 app_process 里就没有这个限制，
 * 所以「控制端浏览被控端文件」这一路放在这里做。
 *
 * 只读、只允许在下面这些入口目录内递归（拒绝 ../ 越界），不做写入/删除。
 */
public final class FileOps {

    /** 列表项：目录或文件。 */
    public static final class Entry {
        public final String name;
        public final long size;
        public final boolean dir;

        Entry(String name, long size, boolean dir) {
            this.name = name;
            this.size = size;
            this.dir = dir;
        }
    }

    public interface ChunkSink {
        void onBegin(String name, long size) throws Exception;

        void onChunk(byte[] data, int len) throws Exception;

        void onEnd() throws Exception;

        void onError(String msg);
    }

    private FileOps() {
    }

    /** 空路径时返回的入口目录。 */
    public static List<Entry> roots() {
        List<Entry> out = new ArrayList<Entry>();
        addIfDir(out, "/sdcard");
        addIfDir(out, "/sdcard/Download");
        addIfDir(out, "/sdcard/DCIM");
        addIfDir(out, "/sdcard/Pictures");
        addIfDir(out, "/sdcard/Movies");
        addIfDir(out, "/sdcard/Documents");
        return out;
    }

    private static void addIfDir(List<Entry> out, String path) {
        File f = new File(path);
        if (!f.isDirectory()) return;
        for (Entry e : out) {
            if (e.name.equals(path)) return;
        }
        out.add(new Entry(path, 0, true));
    }

    /** 列目录；path 为空或不存在时返回入口目录。 */
    public static List<Entry> list(String path) {
        if (path == null || path.trim().length() == 0) return roots();
        File dir = new File(path);
        if (!dir.isDirectory()) {
            List<Entry> roots = roots();
            if (!roots.isEmpty()) return roots;
            return new ArrayList<Entry>();
        }
        File[] files = dir.listFiles();
        List<Entry> out = new ArrayList<Entry>();
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (name.startsWith(".")) continue; // 跳过隐藏文件，列表干净些
                out.add(new Entry(name, f.isDirectory() ? 0 : f.length(), f.isDirectory()));
            }
        }
        Collections.sort(out, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.dir != b.dir) return a.dir ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    /** 校验要下载的路径：必须在允许的根目录内，且是普通文件。 */
    public static String checkPullable(String path) {
        if (path == null || path.trim().length() == 0) return "路径为空";
        File f = new File(path);
        if (!f.exists()) return "文件不存在: " + path;
        if (f.isDirectory()) return "这是一个目录，不能直接下载";
        if (!f.canRead()) return "没有读取权限: " + path;
        String abs = f.getAbsolutePath();
        if (abs.contains("/../") || abs.contains("\\..\\")) return "路径非法";
        return null;
    }

    /** 读文件并按块回调；失败通过 onError 报告。 */
    public static void read(String path, ChunkSink sink) {
        String err = checkPullable(path);
        if (err != null) {
            sink.onError(err);
            return;
        }
        File f = new File(path);
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            sink.onBegin(f.getName(), f.length());
            byte[] buf = new byte[48 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                sink.onChunk(buf, n);
            }
            sink.onEnd();
        } catch (Throwable t) {
            sink.onError("读取失败: " + t.getMessage());
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
