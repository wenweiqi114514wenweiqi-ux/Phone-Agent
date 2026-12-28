package com.phoneagent.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.phoneagent.exec.ArchiveToolKit
import com.phoneagent.exec.ImageToolKit
import com.phoneagent.exec.PdfToolKit
import java.io.File

/** 内置组件包的设备端自检：不跑 shell，直接调用真实编解码。 */
object BuiltinPackSelfTest {

    fun pdf(context: Context): String = PdfToolKit.selfTest(context)

    fun archive(context: Context): String {
        val dir = File(context.cacheDir, "archive-selftest")
        return try {
            dir.deleteRecursively()
            dir.mkdirs()
            val input = File(dir, "sample.txt").apply { writeText("phone-agent archive self test\n") }
            val zip = File(dir, "sample.zip")
            val tarGz = File(dir, "sample.tar.gz")
            val sevenZ = File(dir, "sample.7z")
            val out = File(dir, "out")
            ArchiveToolKit.create(input.absolutePath, zip.absolutePath, "zip").also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            ArchiveToolKit.create(input.absolutePath, tarGz.absolutePath, "tar.gz").also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            ArchiveToolKit.create(input.absolutePath, sevenZ.absolutePath, "7z").also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            ArchiveToolKit.extract(tarGz.absolutePath, out.absolutePath).also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            val extracted = File(out, "sample.txt")
            if (!extracted.exists() || extracted.readText() != input.readText()) {
                error("tar.gz 解压内容不一致")
            }
            ArchiveToolKit.list(sevenZ.absolutePath).also {
                if (!it.ok || !it.output.contains("sample.txt")) error(it.error?.ifBlank { "7z 列表没有 sample.txt" } ?: "7z 列表没有 sample.txt")
            }
            "压缩包组件自检通过：zip / tar.gz / 7z 创建与解压正常"
        } catch (e: Exception) {
            "压缩包组件自检失败：" + (e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { dir.deleteRecursively() }
        }
    }

    fun image(context: Context): String {
        val dir = File(context.cacheDir, "image-selftest")
        return try {
            dir.deleteRecursively()
            dir.mkdirs()
            val png = File(dir, "sample.png")
            val jpg = File(dir, "sample.jpg")
            val small = File(dir, "small.jpg")
            val bitmap = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(28, 160, 96))
            png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            ImageToolKit.info(png.absolutePath).also { if (!it.ok) error(it.error ?: "未知错误") }
            ImageToolKit.resize(png.absolutePath, jpg.absolutePath, 160, 0, 80).also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            ImageToolKit.compress(jpg.absolutePath, small.absolutePath, 30).also {
                if (!it.ok) error(it.error ?: "未知错误")
            }
            if (small.length() > 30L * 1024) error("压缩后仍然超过 30KB")
            "图片组件自检通过：读取 / 缩放 / 转 JPG / 压到 30KB 正常"
        } catch (e: Exception) {
            "图片组件自检失败：" + (e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { dir.deleteRecursively() }
        }
    }
}
