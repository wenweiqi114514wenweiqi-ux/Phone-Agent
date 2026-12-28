package com.phoneagent.exec

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FileOutputStream

/**
 * 内置 PDF 工具包：不依赖 shell 里的 pdftotext/qpdf。
 *
 * 读/写/合并/拆分用 PDFBox-Android；渲染用系统 PdfRenderer（快且不需要额外 native）。
 */
object PdfToolKit {

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }

    fun info(context: Context, path: String): ExecResult {
        init(context)
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        return runCatching {
            PDDocument.load(file).use { doc ->
                val info = doc.documentInformation
                ExecResult(
                    true,
                    buildString {
                        append("PDF：${file.name}\n")
                        append("页数：${doc.numberOfPages}\n")
                        append("加密：${if (doc.isEncrypted) "是" else "否"}\n")
                        append("标题：${info?.title?.ifBlank { "（无）" } ?: "（无）"}\n")
                        append("作者：${info?.author?.ifBlank { "（无）" } ?: "（无）"}\n")
                        append("大小：${String.format("%.2f", file.length() / 1024.0)} KB")
                    },
                )
            }
        }.getOrElse {
            ExecResult(false, "", "读取失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    fun text(context: Context, path: String, startPage: Int, endPage: Int, dest: String?): ExecResult {
        init(context)
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        return runCatching {
            PDDocument.load(file).use { doc ->
                val total = doc.numberOfPages
                val start = startPage.coerceAtLeast(1).let { if (it > total) total else it }
                val end = if (endPage <= 0) total else endPage.coerceIn(start, total)
                val stripper = PDFTextStripper().apply {
                    this.startPage = start
                    this.endPage = end
                    sortByPosition = true
                }
                val text = stripper.getText(doc).trim()
                if (!dest.isNullOrBlank()) {
                    val out = File(dest)
                    out.parentFile?.mkdirs()
                    out.writeText(text)
                    ExecResult(true, "已提取第 $start–$end 页文本 → ${out.absolutePath}（${text.length} 字）")
                } else {
                    val clipped = if (text.length > 30_000) {
                        text.take(30_000) + "\n\n[已截断：全文 ${text.length} 字，传 dest 可写入文件]"
                    } else text
                    ExecResult(true, clipped.ifBlank { "（没有可提取的文本，可能是扫描件）" })
                }
            }
        }.getOrElse {
            ExecResult(false, "", "提取失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    fun merge(context: Context, paths: String, dest: String): ExecResult {
        init(context)
        val sources = paths.split(',').map { it.trim().trim('"') }.filter { it.isNotBlank() }.map(::File)
        if (sources.size < 2) return ExecResult(false, "", "至少传两个 PDF，用逗号分隔")
        val missing = sources.filter { !it.exists() }
        if (missing.isNotEmpty()) return ExecResult(false, "", "文件不存在：" + missing.joinToString { it.path })
        val target = File(dest)
        target.parentFile?.mkdirs()
        return runCatching {
            val merger = PDFMergerUtility()
            sources.forEach { merger.addSource(it) }
            merger.destinationFileName = target.absolutePath
            merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            ExecResult(true, "已合并 ${sources.size} 个 PDF → ${target.absolutePath}")
        }.getOrElse {
            runCatching { target.delete() }
            ExecResult(false, "", "合并失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    fun split(context: Context, path: String, pages: String, destDir: String): ExecResult {
        init(context)
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        val dir = File(destDir).apply { mkdirs() }
        return runCatching {
            PDDocument.load(file).use { source ->
                val total = source.numberOfPages
                val selected = parsePages(pages, total)
                if (selected.isEmpty()) return ExecResult(false, "", "pages 为空，或都超出 1–$total")
                selected.forEach { index ->
                    PDDocument().use { out ->
                        out.importPage(source.getPage(index - 1))
                        val name = file.nameWithoutExtension + "-p" + index + ".pdf"
                        out.save(File(dir, name))
                    }
                }
                ExecResult(true, "已拆出 ${selected.size} 页 → ${dir.absolutePath}（${selected.joinToString(",")}）")
            }
        }.getOrElse {
            ExecResult(false, "", "拆分失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    fun toImages(context: Context, path: String, destDir: String, scale: Float = 2.0f): ExecResult {
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        val dir = File(destDir).apply { mkdirs() }
        val pfd = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
            .getOrElse { return ExecResult(false, "", "打开失败：" + (it.message ?: it.javaClass.simpleName)) }
        return runCatching {
            val renderer = PdfRenderer(pfd)
            try {
                val s = scale.coerceIn(0.5f, 4.0f)
                repeat(renderer.pageCount) { i ->
                    val page = renderer.openPage(i)
                    try {
                        val w = (page.width * s).toInt().coerceAtLeast(1)
                        val h = (page.height * s).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        FileOutputStream(File(dir, file.nameWithoutExtension + "-" + (i + 1) + ".png")).use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                    } finally {
                        page.close()
                    }
                }
                ExecResult(true, "已渲染 ${renderer.pageCount} 页 → ${dir.absolutePath}")
            } finally {
                renderer.close()
            }
        }.getOrElse {
            ExecResult(false, "", "渲染失败：" + (it.message ?: it.javaClass.simpleName))
        }.also {
            runCatching { pfd.close() }
        }
    }

    fun selfTest(context: Context): String {
        init(context)
        val tmp = File(context.cacheDir, "pdf-selftest-${System.currentTimeMillis()}.pdf")
        return runCatching {
            PDDocument().use { doc ->
                doc.addPage(PDPage())
                doc.save(tmp)
            }
            val info = info(context, tmp.absolutePath)
            if (!info.ok) error(info.error ?: "PDF 自检读取失败")
            val text = text(context, tmp.absolutePath, 1, 1, null)
            if (!text.ok) error(text.error ?: "PDF 自检文本提取失败")
            "PDF 组件自检通过：创建/读取/页数/文本提取正常"
        }.getOrElse {
            "PDF 组件自检失败：" + (it.message ?: it.javaClass.simpleName)
        }.also { tmp.delete() }
    }

    private fun parsePages(raw: String, total: Int): List<Int> {
        val text = raw.trim()
        if (text.isBlank() || text == "all") return (1..total).toList()
        val result = sortedSetOf<Int>()
        text.split(',', '，').forEach { part ->
            val token = part.trim()
            if (token.isEmpty()) return@forEach
            val dash = token.indexOf('-')
            if (dash > 0) {
                val a = token.substring(0, dash).trim().toIntOrNull()
                val b = token.substring(dash + 1).trim().toIntOrNull()
                if (a != null && b != null) {
                    (a.coerceAtLeast(1)..b.coerceAtMost(total)).forEach { result += it }
                }
            } else {
                token.toIntOrNull()?.let { if (it in 1..total) result += it }
            }
        }
        return result.toList()
    }
}
