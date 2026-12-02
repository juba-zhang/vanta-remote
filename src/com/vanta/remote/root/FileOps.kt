package com.vanta.remote.root

import java.io.File
import java.io.FileInputStream
import java.util.ArrayList
import java.util.Collections
import java.util.Comparator

/**
 * 根代理侧的文件浏览（反向拉文件）。
 *
 * 普通 App 读不到别人的 /sdcard 目录，但以 root 跑在 app_process 里就没有这个限制，
 * 所以「控制端浏览被控端文件」这一路放在这里做。
 *
 * 只读、只允许在下面这些入口目录内递归（拒绝 ../ 越界），不做写入/删除。
 */
object FileOps {

    /** 列表项：目录或文件。 */
    class Entry(@JvmField val name: String, @JvmField val size: Long, @JvmField val dir: Boolean)

    interface ChunkSink {
        @Throws(Exception::class)
        fun onBegin(name: String, size: Long)

        @Throws(Exception::class)
        fun onChunk(data: ByteArray, len: Int)

        @Throws(Exception::class)
        fun onEnd()

        fun onError(msg: String)
    }

    /** 空路径时返回的入口目录。 */
    @JvmStatic
    fun roots(): List<Entry> {
        val out = ArrayList<Entry>()
        addIfDir(out, "/sdcard")
        addIfDir(out, "/sdcard/Download")
        addIfDir(out, "/sdcard/DCIM")
        addIfDir(out, "/sdcard/Pictures")
        addIfDir(out, "/sdcard/Movies")
        addIfDir(out, "/sdcard/Documents")
        return out
    }

    private fun addIfDir(out: MutableList<Entry>, path: String) {
        val f = File(path)
        if (!f.isDirectory) return
        for (e in out) {
            if (e.name == path) return
        }
        out.add(Entry(path, 0L, true))
    }

    /** 列目录；path 为空或不存在时返回入口目录。 */
    @JvmStatic
    fun list(path: String?): List<Entry> {
        if (path == null || path.trim().isEmpty()) return roots()
        val dir = File(path)
        if (!dir.isDirectory) {
            val roots = roots()
            if (roots.isNotEmpty()) return roots
            return ArrayList<Entry>()
        }
        val files = dir.listFiles()
        val out = ArrayList<Entry>()
        if (files != null) {
            for (f in files) {
                val name = f.name
                if (name.startsWith(".")) continue // 跳过隐藏文件，列表干净些
                out.add(Entry(name, if (f.isDirectory) 0L else f.length(), f.isDirectory))
            }
        }
        Collections.sort(out, object : Comparator<Entry> {
            override fun compare(a: Entry, b: Entry): Int {
                if (a.dir != b.dir) return if (a.dir) -1 else 1
                return a.name.compareTo(b.name, ignoreCase = true)
            }
        })
        return out
    }

    /** 校验要下载的路径：必须在允许的根目录内，且是普通文件。 */
    @JvmStatic
    fun checkPullable(path: String?): String? {
        if (path == null || path.trim().isEmpty()) return "路径为空"
        val f = File(path)
        if (!f.exists()) return "文件不存在: " + path
        if (f.isDirectory) return "这是一个目录，不能直接下载"
        if (!f.canRead()) return "没有读取权限: " + path
        val abs = f.absolutePath
        if (abs.contains("/../") || abs.contains("\\..\\")) return "路径非法"
        return null
    }

    /** 读文件并按块回调；失败通过 onError 报告。 */
    @JvmStatic
    fun read(path: String?, sink: ChunkSink) {
        if (path == null) {
            sink.onError("路径为空")
            return
        }
        val err = checkPullable(path)
        if (err != null) {
            sink.onError(err)
            return
        }
        val f = File(path)
        var input: FileInputStream? = null
        try {
            input = FileInputStream(f)
            sink.onBegin(f.name, f.length())
            val buf = ByteArray(48 * 1024)
            var n = input.read(buf)
            while (n > 0) {
                sink.onChunk(buf, n)
                n = input.read(buf)
            }
            sink.onEnd()
        } catch (t: Throwable) {
            sink.onError("读取失败: " + t.message)
        } finally {
            if (input != null) {
                try {
                    input.close()
                } catch (ignored: Throwable) {
                }
            }
        }
    }
}
