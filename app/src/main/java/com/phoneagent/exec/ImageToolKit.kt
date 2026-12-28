package com.phoneagent.exec

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 内置图片工具包：不依赖 ImageMagick，也不需要 shell。
 * 覆盖常见创作者需求：看尺寸/格式、转格式、缩放、裁剪、压到指定体积。
 */
object ImageToolKit {

    fun info(path: String): ExecResult {
        if (path.isBlank()) return ExecResult(false, "", "缺少 path 参数")
        val file = File(path)
        if (!file.exists()) return ExecResult(false, "", "文件不存在：$path")
        if (file.length() == 0L) return ExecResult(false, "", "文件是空的：$path")
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return ExecResult(false, "", "不是 Android 能识别的图片格式：${file.name}")
        }
        return ExecResult(
            true,
            "图片：${file.name}\n尺寸：${opts.outWidth} × ${opts.outHeight}\n" +
                "格式：${opts.outMimeType ?: "未知"}\n大小：${String.format("%.2f", file.length() / 1024.0)} KB",
        )
    }

    fun convert(src: String, dest: String, quality: Int = 88): ExecResult {
        if (src.isBlank() || dest.isBlank()) return ExecResult(false, "", "缺少 src 或 dest 参数")
        val source = File(src)
        if (!source.exists()) return ExecResult(false, "", "文件不存在：$src")
        val target = File(dest)
        target.parentFile?.mkdirs()
        val format = compressFormat(target.name)
            ?: return ExecResult(false, "", "dest 必须是 .jpg/.jpeg/.png/.webp")
        return try {
            val bitmap = decode(source) ?: return ExecResult(false, "", "解码失败：$src")
            writeBitmap(bitmap, target, format, quality)
            ExecResult(true, "已转换 → ${target.absolutePath}（${target.length() / 1024} KB）")
        } catch (e: Exception) {
            ExecResult(false, "", "转换失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    fun resize(src: String, dest: String, width: Int, height: Int, quality: Int = 88): ExecResult {
        if (src.isBlank() || dest.isBlank()) return ExecResult(false, "", "缺少 src 或 dest 参数")
        val source = File(src)
        if (!source.exists()) return ExecResult(false, "", "文件不存在：$src")
        if (width <= 0 && height <= 0) return ExecResult(false, "", "width/height 至少传一个正整数")
        val target = File(dest)
        target.parentFile?.mkdirs()
        val format = compressFormat(target.name)
            ?: return ExecResult(false, "", "dest 必须是 .jpg/.jpeg/.png/.webp")
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            if (bounds.outWidth <= 0) return ExecResult(false, "", "解码失败：$src")
            val outW: Int
            val outH: Int
            if (width <= 0) {
                outH = height
                outW = (bounds.outWidth.toLong() * height / bounds.outHeight).toInt().coerceAtLeast(1)
            } else if (height <= 0) {
                outW = width
                outH = (bounds.outHeight.toLong() * width / bounds.outWidth).toInt().coerceAtLeast(1)
            } else {
                outW = width
                outH = height
            }
            val bitmap = decode(source) ?: return ExecResult(false, "", "解码失败：$src")
            val scaled = Bitmap.createScaledBitmap(bitmap, outW, outH, true)
            if (scaled !== bitmap) bitmap.recycle()
            writeBitmap(scaled, target, format, quality)
            ExecResult(true, "已缩放 → ${target.absolutePath}（${outW} × ${outH}，${target.length() / 1024} KB）")
        } catch (e: Exception) {
            ExecResult(false, "", "缩放失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    fun crop(src: String, dest: String, x: Int, y: Int, width: Int, height: Int, quality: Int = 88): ExecResult {
        if (src.isBlank() || dest.isBlank()) return ExecResult(false, "", "缺少 src 或 dest 参数")
        if (width <= 0 || height <= 0) return ExecResult(false, "", "width/height 必须是正整数")
        val source = File(src)
        if (!source.exists()) return ExecResult(false, "", "文件不存在：$src")
        val target = File(dest)
        target.parentFile?.mkdirs()
        val format = compressFormat(target.name)
            ?: return ExecResult(false, "", "dest 必须是 .jpg/.jpeg/.png/.webp")
        return try {
            val bitmap = decode(source) ?: return ExecResult(false, "", "解码失败：$src")
            val left = x.coerceAtLeast(0)
            val top = y.coerceAtLeast(0)
            if (left + width > bitmap.width || top + height > bitmap.height) {
                bitmap.recycle()
                return ExecResult(false, "", "裁剪区域超出图片（${bitmap.width} × ${bitmap.height}）")
            }
            val cropped = Bitmap.createBitmap(bitmap, left, top, width, height)
            if (cropped !== bitmap) bitmap.recycle()
            writeBitmap(cropped, target, format, quality)
            ExecResult(true, "已裁剪 → ${target.absolutePath}（${width} × ${height}）")
        } catch (e: Exception) {
            ExecResult(false, "", "裁剪失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** 压到接近目标体积：优先降 quality，仍超标再按比例缩图。 */
    fun compress(src: String, dest: String, maxKb: Int): ExecResult {
        if (src.isBlank() || dest.isBlank()) return ExecResult(false, "", "缺少 src 或 dest 参数")
        if (maxKb <= 0) return ExecResult(false, "", "max_kb 必须是正整数")
        val source = File(src)
        if (!source.exists()) return ExecResult(false, "", "文件不存在：$src")
        val target = File(dest)
        target.parentFile?.mkdirs()
        val format = compressFormat(target.name)
            ?: return ExecResult(false, "", "dest 必须是 .jpg/.jpeg/.png/.webp")
        if (format == Bitmap.CompressFormat.PNG) {
            return ExecResult(false, "", "PNG 不支持质量压缩，请把 dest 改成 .jpg 或 .webp")
        }
        val limit = maxKb.toLong() * 1024
        return try {
            var bitmap = decode(source) ?: return ExecResult(false, "", "解码失败：$src")
            var scale = 1.0
            var attempt = 0
            while (attempt < 6) {
                attempt++
                val trial85 = encode(bitmap, format, 85)
                if (trial85.size <= limit) {
                    target.writeBytes(trial85)
                    bitmap.recycle()
                    return ExecResult(true, "已压缩 → ${target.absolutePath}（${target.length() / 1024} KB，目标 ≤ ${maxKb} KB）")
                }
                // 简单二分 quality
                var low = 20
                var high = 85
                var best: ByteArray? = null
                repeat(7) {
                    val mid = (low + high) / 2
                    val trial = encode(bitmap, format, mid)
                    if (trial.size <= limit) {
                        best = trial
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                if (best != null) {
                    target.writeBytes(best!!)
                    bitmap.recycle()
                    return ExecResult(true, "已压缩 → ${target.absolutePath}（${target.length() / 1024} KB，目标 ≤ ${maxKb} KB）")
                }
                if (scale <= 0.2) break
                scale *= 0.75
                val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
                val next = Bitmap.createScaledBitmap(bitmap, w, h, true)
                if (next !== bitmap) bitmap.recycle()
                bitmap = next
            }
            bitmap.recycle()
            ExecResult(false, "", "压不到 ${maxKb}KB，建议换更小的尺寸或目标体积")
        } catch (e: Exception) {
            ExecResult(false, "", "压缩失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    // ---------------- 内部 ----------------

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        // 超过 4096 像素先降采样，避免手机 OOM
        while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun writeBitmap(bitmap: Bitmap, target: File, format: Bitmap.CompressFormat, quality: Int) {
        FileOutputStream(target).use { output ->
            val ok = bitmap.compress(format, quality.coerceIn(1, 100), output)
            if (!ok) throw IllegalStateException("系统编码器拒绝写出 ${target.name}")
        }
        bitmap.recycle()
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(format, quality.coerceIn(1, 100), out)
        return out.toByteArray()
    }

    private fun compressFormat(name: String): Bitmap.CompressFormat? = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> Bitmap.CompressFormat.WEBP
        else -> null
    }
}
