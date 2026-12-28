package com.phoneagent.exec

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 内置压缩包工具包：zip 之外支持 tar / tar.gz / tar.bz2 / 7z。
 *
 * 不依赖设备里的 zip/7z 命令，也不需要 Root；压缩包只在本 App 进程里读写。
 * 所有解压路径都做 Zip Slip 防护，拒绝 `..`、绝对路径和 symlink。
 */
object ArchiveToolKit {

    private const val MAX_ENTRIES = 20_000
    private const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024

    data class EntryInfo(val name: String, val size: Long, val directory: Boolean)

    fun create(src: String, dest: String, format: String?): ExecResult {
        if (src.isBlank()) return ExecResult(false, "", "缺少 src 参数")
        if (dest.isBlank()) return ExecResult(false, "", "缺少 dest 参数")
        val roots = src.split(',').map { it.trim().trim('"') }.filter { it.isNotBlank() }.map(::File)
        if (roots.isEmpty()) return ExecResult(false, "", "src 为空")
        val missing = roots.filter { !it.exists() }
        if (missing.isNotEmpty()) {
            return ExecResult(false, "", "找不到：" + missing.joinToString(", ") { it.path })
        }
        val destFile = File(dest)
        destFile.parentFile?.mkdirs()
        if (destFile.exists() && !destFile.delete()) {
            return ExecResult(false, "", "目标已存在且无法覆盖：${destFile.path}")
        }
        val fmt = (format?.trim()?.lowercase().takeUnless { it.isNullOrBlank() }
            ?: destFile.name.substringAfterLast('.', "").lowercase()).let {
            when (it) {
                "tgz", "tar.gz" -> "tar.gz"
                "tbz", "tbz2", "tar.bz2" -> "tar.bz2"
                "zip", "tar", "7z" -> it
                else -> ""
            }
        }
        if (fmt.isBlank()) {
            return ExecResult(false, "", "无法识别格式：请把 dest 写成 .zip/.tar/.tar.gz/.tar.bz2/.7z，或传 format")
        }
        val destCanonical = runCatching { destFile.canonicalPath }.getOrDefault(destFile.absolutePath)
        var count = 0
        var bytes = 0L
        val stripRootName = roots.size == 1 && roots[0].isDirectory
        try {
            openWriter(destFile, fmt).use { writer ->
                fun put(file: File, relative: String) {
                    if (runCatching { file.canonicalPath }.getOrDefault(file.absolutePath) == destCanonical) return
                    val name = relative.trim('/').replace('\\', '/')
                    if (file.isDirectory) {
                        if (name.isNotEmpty()) writer.addDirectory(name)
                        file.listFiles()?.sortedBy { it.name }?.forEach { child ->
                            val rel = if (relative.isEmpty()) child.name else "$relative/${child.name}"
                            put(child, rel)
                        }
                    } else {
                        if (name.isEmpty()) return
                        writer.addFile(name, file)
                        count++
                        bytes += file.length()
                    }
                }
                roots.forEach { root ->
                    if (stripRootName) put(root, "") else put(root, root.name)
                }
                writer.finish()
            }
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            return ExecResult(false, "", "打包失败：" + (e.message ?: e.javaClass.simpleName))
        }
        if (count == 0) return ExecResult(false, "", "源里没有可打包的文件")
        val size = String.format("%.2f", destFile.length() / 1024.0 / 1024.0)
        return ExecResult(true, "已打包 $count 个文件 → ${destFile.absolutePath}（$size MB，$fmt）")
    }

    fun extract(path: String, dest: String): ExecResult {
        if (path.isBlank()) return ExecResult(false, "", "缺少 path 参数")
        if (dest.isBlank()) return ExecResult(false, "", "缺少 dest 参数")
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        val destDir = File(dest).apply { mkdirs() }
        val prefix = runCatching { destDir.canonicalPath + File.separator }
            .getOrDefault(destDir.absolutePath + "/")
        var count = 0
        var total = 0L
        try {
            openReader(file).use { reader ->
                while (true) {
                    val entry = reader.next() ?: break
                    if (count >= MAX_ENTRIES) throw IllegalStateException("条目超过 $MAX_ENTRIES，已中止")
                    if (entry.directory) {
                        safeTarget(destDir, prefix, entry.name)?.mkdirs()
                        continue
                    }
                    val out = safeTarget(destDir, prefix, entry.name)
                        ?: return ExecResult(false, "", "压缩包里有危险路径，已中止：${entry.name}")
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { output ->
                        reader.copyCurrent(output)
                    }
                    total += entry.size.coerceAtLeast(0)
                    if (total > MAX_TOTAL_BYTES) throw IllegalStateException("解压后超过 2 GB，已中止")
                    count++
                }
            }
        } catch (e: Exception) {
            return ExecResult(false, "", "解压失败：" + (e.message ?: e.javaClass.simpleName))
        }
        return ExecResult(true, "已解压 $count 个文件到 ${destDir.absolutePath}")
    }

    fun list(path: String): ExecResult {
        if (path.isBlank()) return ExecResult(false, "", "缺少 path 参数")
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        return try {
            val entries = mutableListOf<EntryInfo>()
            openReader(file).use { reader ->
                while (true) {
                    val entry = reader.next() ?: break
                    if (entries.size >= 200) break
                    entries += EntryInfo(entry.name, entry.size, entry.directory)
                }
            }
            val lines = entries.joinToString("\n") {
                (if (it.directory) "DIR  " else "     ") + it.name + "  " + it.size + "B"
            }
            ExecResult(true, "共 ${entries.size} 个条目（最多显示 200 个）：\n$lines")
        } catch (e: Exception) {
            ExecResult(false, "", "读取失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    // ---------------- 读写适配 ----------------

    private fun openWriter(dest: File, fmt: String): ArchiveWriter = when (fmt) {
        "zip" -> ZipWriter(dest)
        "tar" -> TarWriter(FileOutputStream(dest), gzip = false)
        "tar.gz" -> TarWriter(FileOutputStream(dest), gzip = true)
        "tar.bz2" -> TarWriter(FileOutputStream(dest), bzip2 = true)
        "7z" -> SevenZWriter(dest)
        else -> error("不支持的格式 $fmt")
    }

    private fun openReader(file: File): ArchiveReader {
        val name = file.name.lowercase()
        return when {
            name.endsWith(".zip") -> ZipReader(file)
            name.endsWith(".7z") -> SevenZReader(file)
            name.endsWith(".tar.gz") || name.endsWith(".tgz") ->
                TarReader(TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))).buffered()))
            name.endsWith(".tar.bz2") || name.endsWith(".tbz") || name.endsWith(".tbz2") ->
                TarReader(TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))).buffered()))
            name.endsWith(".tar") -> TarReader(TarArchiveInputStream(BufferedInputStream(FileInputStream(file))))
            else -> throw IllegalArgumentException("无法识别压缩格式：${file.name}（支持 zip/tar/tar.gz/tar.bz2/7z）")
        }
    }

    private fun safeTarget(destDir: File, prefix: String, rawName: String): File? {
        val name = rawName.replace('\\', '/')
        if (name.isBlank() || name.startsWith("/") || name.contains("..")) return null
        val out = File(destDir, name)
        val canonical = runCatching { out.canonicalPath }.getOrNull() ?: return null
        if (!canonical.startsWith(prefix)) return null
        return out
    }

    private interface ArchiveWriter : AutoCloseable {
        fun addDirectory(name: String)
        fun addFile(name: String, file: File)
        fun finish()
    }

    private class ZipWriter(dest: File) : ArchiveWriter {
        private val out = ZipOutputStream(BufferedOutputStream(FileOutputStream(dest))).apply { setLevel(6) }
        override fun addDirectory(name: String) {
            out.putNextEntry(ZipEntry("$name/"))
            out.closeEntry()
        }
        override fun addFile(name: String, file: File) {
            out.putNextEntry(ZipEntry(name))
            FileInputStream(file).use { it.copyTo(out) }
            out.closeEntry()
        }
        override fun finish() = out.finish()
        override fun close() = out.close()
    }

    private class TarWriter(
        raw: FileOutputStream,
        gzip: Boolean = false,
        bzip2: Boolean = false,
    ) : ArchiveWriter {
        private val out = TarArchiveOutputStream(
            when {
                gzip -> GzipCompressorOutputStream(BufferedOutputStream(raw))
                bzip2 -> org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream(
                    BufferedOutputStream(raw)
                )
                else -> BufferedOutputStream(raw)
            }
        ).apply { setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX) }

        override fun addDirectory(name: String) {
            val entry = TarArchiveEntry("$name/")
            out.putArchiveEntry(entry)
            out.closeArchiveEntry()
        }

        override fun addFile(name: String, file: File) {
            val entry = TarArchiveEntry(file, name)
            entry.size = file.length()
            out.putArchiveEntry(entry)
            FileInputStream(file).use { it.copyTo(out) }
            out.closeArchiveEntry()
        }

        override fun finish() = out.finish()
        override fun close() = out.close()
    }

    private class SevenZWriter(dest: File) : ArchiveWriter {
        private val out = SevenZOutputFile(dest).apply { setContentCompression(SevenZMethod.LZMA2) }
        override fun addDirectory(name: String) {
            val entry = SevenZArchiveEntry()
            entry.name = "$name/"
            entry.isDirectory = true
            entry.setHasStream(false)
            out.putArchiveEntry(entry)
            out.closeArchiveEntry()
        }
        override fun addFile(name: String, file: File) {
            val entry = SevenZArchiveEntry()
            entry.name = name
            entry.setHasStream(true)
            entry.size = file.length()
            out.putArchiveEntry(entry)
            FileInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            out.closeArchiveEntry()
        }
        override fun finish() = out.finish()
        override fun close() = out.close()
    }

    private data class RawEntry(val name: String, val size: Long, val directory: Boolean)

    private interface ArchiveReader : AutoCloseable {
        fun next(): RawEntry?
        fun copyCurrent(out: java.io.OutputStream)
    }

    private class ZipReader(file: File) : ArchiveReader {
        private val zip = ZipFile(file)
        private val entries = zip.entries()
        private var current: ZipEntry? = null
        override fun next(): RawEntry? {
            if (!entries.hasMoreElements()) return null
            val e = entries.nextElement()
            current = e
            return RawEntry(e.name, e.size, e.isDirectory)
        }
        override fun copyCurrent(out: java.io.OutputStream) {
            val e = current ?: return
            zip.getInputStream(e).use { it.copyTo(out) }
        }
        override fun close() = zip.close()
    }

    private class TarReader(private val input: TarArchiveInputStream) : ArchiveReader {
        private var current: TarArchiveEntry? = null
        override fun next(): RawEntry? {
            val e = input.nextTarEntry ?: return null
            current = e
            return RawEntry(e.name, e.size, e.isDirectory || e.isSymbolicLink)
        }
        override fun copyCurrent(out: java.io.OutputStream) {
            input.copyTo(out)
        }
        override fun close() = input.close()
    }

    private class SevenZReader(file: File) : ArchiveReader {
        private val archive = SevenZFile(file)
        private var current: SevenZArchiveEntry? = null
        override fun next(): RawEntry? {
            val e = archive.nextEntry ?: return null
            current = e
            return RawEntry(e.name, e.size, e.isDirectory || e.isAntiItem)
        }
        override fun copyCurrent(out: java.io.OutputStream) {
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = archive.read(buf)
                if (n < 0) break
                if (n == 0) continue
                out.write(buf, 0, n)
            }
        }
        override fun close() = archive.close()
    }
}
