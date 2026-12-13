package com.vanta.remote.host

import android.content.Context
import android.os.Environment

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 接收控制端推送过来的文件。
 *
 * 落盘位置：应用外部私有目录下的 Download 子目录，例如
 *   /sdcard/Android/data/com.vanta.remote/files/Download/<文件名>
 * 这个位置不需要任何存储权限，文件管理器里也能看到。
 */
class FileReceiver(context: Context, private val log: Log) {

    interface Log {
        fun log(msg: String)
    }

    private val ctx: Context = context.applicationContext

    private var out: FileOutputStream? = null
    private var target: File? = null
    private var name: String? = null
    private var size: Long = 0
    private var written: Long = 0
    private var lastReport: Long = 0

    fun currentName(): String? {
        return name
    }

    @Synchronized
    fun begin(fileName: String?, totalSize: Long): Long {
        closeQuietly()
        try {
            val d = dir(ctx)
            val n = sanitize(fileName)
            name = n
            val part = File(d, n + ".vpart")
            target = part
            size = totalSize
            val existing = if (part.exists()) {
                val len = part.length()
                if (totalSize > 0 && len > totalSize) {
                    part.delete()
                    0L
                } else len
            } else 0L
            written = existing
            lastReport = if (totalSize > 0) existing * 100 / totalSize else 0L
            out = FileOutputStream(part, existing > 0)
            log.log("接收文件: " + part.name + " (" + (size / 1024) + " KB, 续传自 " + (existing / 1024) + " KB)")
            return existing
        } catch (t: Throwable) {
            log.log("接收文件失败: " + t)
            return -1L
        }
    }

    @Synchronized
    fun chunk(data: ByteArray) {
        val o = out ?: return
        try {
            o.write(data)
            written += data.size
            val pct = if (size > 0) written * 100 / size else 0L
            if (pct >= lastReport + 10 && pct < 100) {
                lastReport = pct
                log.log("接收进度 " + pct + "%")
            }
        } catch (t: Throwable) {
            log.log("写入文件失败: " + t)
            closeQuietly()
        }
    }

    @Synchronized
    fun end() {
        val o = out ?: return
        try {
            o.flush()
            o.close()
        } catch (_: Throwable) {
        }
        out = null
        val part = target
        var finalT: File? = part
        if (part != null && part.exists()) {
            try {
                val f = unique(dir(ctx), name ?: part.name)
                if (part.renameTo(f)) finalT = f
            } catch (_: Throwable) {
            }
        }
        log.log("文件已保存: " + (finalT?.absolutePath ?: "?") +
                " (" + (written / 1024) + " KB)")
        try {
            if (finalT != null && (size <= 0 || written >= size)) {
                com.vanta.remote.util.FileHistory.add(ctx, finalT.name, finalT.absolutePath, written)
            }
        } catch (_: Throwable) {
        }
        name = null
        size = 0
        written = 0
    }

    @Synchronized
    fun abort() {
        closeQuietly()
        val t = target
        if (t != null) {
            log.log("已暂停接收: " + t.name + "（下次同名文件将断点续传）")
        }
        name = null
        size = 0
        written = 0
    }

    private fun closeQuietly() {
        val o = out
        if (o != null) {
            try {
                o.close()
            } catch (_: IOException) {
            }
            out = null
        }
    }

    companion object {

        @JvmStatic
        fun dir(ctx: Context): File {
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(ctx.filesDir, "Download")
            if (!base.exists()) base.mkdirs()
            return base
        }

        /** 去掉路径分隔符等危险字符，避免写到目录外。 */
        private fun sanitize(n: String?): String {
            if (n == null || n.length == 0) return "vanta_file"
            var s = n.replace('\\', '_').replace('/', '_').replace("..", "_")
            if (s.length > 120) {
                var ext = ""
                val dot = s.lastIndexOf('.')
                if (dot > 0 && s.length - dot <= 10) ext = s.substring(dot)
                s = s.substring(0, 110) + ext
            }
            return s
        }

        private fun unique(dir: File, name: String): File {
            val f = File(dir, name)
            if (!f.exists()) return f
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            for (i in 1 until 1000) {
                val c = File(dir, base + "(" + i + ")" + ext)
                if (!c.exists()) return c
            }
            return File(dir, System.currentTimeMillis().toString() + "_" + name)
        }
    }
}
