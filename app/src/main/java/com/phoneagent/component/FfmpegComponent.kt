package com.phoneagent.component

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.phoneagent.data.SettingsRepository
import com.phoneagent.exec.RootShell
import com.phoneagent.exec.ShizukuManager
import com.phoneagent.util.AppLog
import com.phoneagent.util.StorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * 创作者特殊组件：FFmpeg + ffprobe。
 *
 * 和 Python 运行时不同，这个组件默认关闭、不随 APK 分发、不自动下载：
 * 普通用户看不到，也不需要为它付出安装包体积；创作者自己把 ffmpeg-arm64.zip
 * 导进来，App 只负责校验、安装到 /data/local/tmp 并建立软链。
 */
class FfmpegComponent(
    private val context: Context,
    private val settings: SettingsRepository,
    private val shizukuManager: ShizukuManager,
) {

    enum class Status {
        DISABLED,
        UNKNOWN,
        NOT_INSTALLED,
        PREPARING,
        READY,
        NEED_PERMISSION,
        NEED_SHELL,
        ERROR,
    }

    data class State(
        val status: Status = Status.DISABLED,
        val version: String? = null,
        val progress: Float? = null,
        val message: String = "",
        val detail: String = "",
        val installedBytes: Long = 0L,
    )

    private val _state = MutableStateFlow(
        if (settings.ffmpegCreatorEnabled) State(status = Status.UNKNOWN)
        else State(status = Status.DISABLED, message = "创作者组件默认关闭，普通用户无需下载")
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()

    fun isEnabled(): Boolean = settings.ffmpegCreatorEnabled

    fun isReady(): Boolean = _state.value.status == Status.READY

    fun setEnabled(enabled: Boolean) {
        settings.ffmpegCreatorEnabled = enabled
        if (!enabled) {
            _state.value = State(status = Status.DISABLED)
        } else if (_state.value.status == Status.DISABLED) {
            _state.value = State(status = Status.UNKNOWN, message = "等待检测")
        }
    }

    fun promptBlock(): String {
        if (!isEnabled() || !isReady()) return ""
        val v = _state.value.version ?: settings.ffmpegCreatorVersion.ifBlank { "已安装" }
        return buildString {
            append("\n## 创作者组件（FFmpeg）\n")
            append("- FFmpeg/ffprobe ")
            append(v)
            append("：已就绪，可在 shell_exec 里直接使用 ffmpeg、ffprobe。\n")
            append("- 只用于转码、抽帧、剪辑、音频提取等创作者任务；普通文件操作不要调用它。\n")
            append("- 组件在 /data/local/tmp/phoneagent/opt/ffmpeg，不需要用户再次下载。\n")
        }
    }

    /** 是否命令里点名了 ffmpeg/ffprobe，用于失败时给出组件提示。 */
    fun isFfmpegCommand(command: String): Boolean = FFMPEG_REF.containsMatchIn(command)

    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (!isEnabled()) {
            _state.value = State(status = Status.DISABLED)
            return@withContext
        }
        if (_state.value.status == Status.PREPARING) return@withContext
        val block = executionBlocker()
        if (block != null) {
            _state.value = State(status = block.first, message = block.second)
            return@withContext
        }
        val result = runShell("$ROOT/bin/ffmpeg -version 2>&1")
        val line = result.output.lineSequence().firstOrNull { it.startsWith("ffmpeg version") }?.trim()
        if (result.ok && line != null) {
            settings.ffmpegCreatorVersion = line.removePrefix("ffmpeg version ").substringBefore(' ')
            _state.value = State(
                status = Status.READY,
                version = line.removePrefix("ffmpeg version ").substringBefore(' '),
                message = "已就绪，可使用 ffmpeg / ffprobe",
                installedBytes = installedBytes(),
            )
        } else if (result.output.contains("No such file") || result.output.contains("not found")) {
            _state.value = State(status = Status.NOT_INSTALLED, message = "尚未导入组件包")
        } else {
            _state.value = State(
                status = Status.ERROR,
                message = "检测失败",
                detail = result.output.take(500),
            )
        }
    }

    /** 从系统文件选择器拿到的 zip 导入；只接受包含 ffmpeg、ffprobe 的 arm64 包。 */
    suspend fun install(uri: Uri): Boolean = mutex.withLock {
        if (!isEnabled()) {
            _state.value = State(status = Status.DISABLED)
            return@withLock false
        }
        withContext(Dispatchers.IO) {
            val block = executionBlocker()
            if (block != null) {
                _state.value = State(status = block.first, message = block.second)
                return@withContext false
            }
            if (!StorageAccess.hasAccess(context)) {
                _state.value = State(
                    status = Status.NEED_PERMISSION,
                    message = "需要「所有文件访问权限」，用于把组件包解压到下载目录",
                )
                return@withContext false
            }
            val free = freeBytes()
            if (free in 1L until MIN_FREE_BYTES) {
                _state.value = State(
                    status = Status.ERROR,
                    message = "存储空间不足，FFmpeg 至少需要 ${MIN_FREE_BYTES / 1024 / 1024} MB",
                )
                return@withContext false
            }
            _state.value = State(status = Status.PREPARING, progress = 0.02f, message = "正在读取组件包…")
            val tmp = File(context.cacheDir, "ffmpeg-pack-${System.currentTimeMillis()}.zip")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("无法读取所选文件")
                installZip(tmp)
            } catch (e: Exception) {
                AppLog.error("component", "FFmpeg 组件导入失败", e)
                _state.value = State(
                    status = Status.ERROR,
                    message = "导入失败",
                    detail = (e.message ?: e.javaClass.simpleName).take(1000),
                )
                false
            } finally {
                runCatching { tmp.delete() }
            }
        }
    }

    suspend fun selfTest(): String = withContext(Dispatchers.IO) {
        if (!isEnabled()) return@withContext "创作者组件未启用"
        val ff = runShell("$ROOT/bin/ffmpeg -version 2>&1")
        val fp = runShell("$ROOT/bin/ffprobe -version 2>&1")
        if (ff.ok && fp.ok) {
            val a = ff.output.lineSequence().firstOrNull { it.startsWith("ffmpeg version") }?.trim() ?: "ffmpeg ok"
            val b = fp.output.lineSequence().firstOrNull { it.startsWith("ffprobe version") }?.trim() ?: "ffprobe ok"
            "$a\n$b\n自检通过：ffmpeg + ffprobe 均可执行"
        } else {
            "自检失败：\n" + (ff.output + "\n" + fp.output).take(800)
        }
    }

    suspend fun uninstall() = withContext(Dispatchers.IO) {
        val result = runShell(
            "rm -rf $ROOT/opt/ffmpeg; rm -f $ROOT/bin/ffmpeg $ROOT/bin/ffprobe"
        )
        if (result.ok) {
            settings.ffmpegCreatorVersion = ""
            _state.value = State(
                status = if (isEnabled()) Status.NOT_INSTALLED else Status.DISABLED,
                message = "已卸载 FFmpeg 组件",
            )
        } else {
            _state.value = State(status = Status.ERROR, message = "卸载失败", detail = result.output.take(500))
        }
    }

    /** 外层“清理全部组件”已经把整个 ROOT 删掉，这里只同步内存状态。 */
    fun resetAfterRootCleared() {
        settings.ffmpegCreatorVersion = ""
        _state.value = State(
            status = if (isEnabled()) Status.NOT_INSTALLED else Status.DISABLED,
            message = if (isEnabled()) "尚未导入组件包" else "创作者组件默认关闭，普通用户无需下载",
        )
    }

    // ---------------- 内部 ----------------

    private suspend fun installZip(zipFile: File): Boolean {
        val staging = stagingDir()
        staging.deleteRecursively()
        staging.mkdirs()
        _state.value = _state.value.copy(status = Status.PREPARING, progress = 0.12f, message = "正在解压组件包…")
        val extracted = File(staging, "extracted").apply { mkdirs() }
        var entries = 0
        var totalBytes = 0L
        try {
            ZipInputStream(zipFile.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    entries++
                    if (entries > 500) throw IllegalStateException("组件包条目过多")
                    val name = entry.name.replace('\\', '/')
                    if (name.contains("..") || name.startsWith("/")) throw IllegalStateException("组件包路径异常：$name")
                    val out = File(extracted, name)
                    if (!out.canonicalPath.startsWith(extracted.canonicalPath + File.separator)) {
                        throw IllegalStateException("组件包路径异常：$name")
                    }
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n <= 0) break
                            totalBytes += n
                            if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                throw IllegalStateException("组件包解压后超过 200 MB")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                    if (entries % 3 == 0) {
                        _state.value = _state.value.copy(progress = 0.12f + (entries.coerceAtMost(30) / 30f) * 0.36f)
                    }
                }
            }
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
        val ffmpeg = findExecutable(extracted, "ffmpeg")
            ?: throw IllegalStateException("组件包里没有 ffmpeg（需要 arm64 静态版本）")
        val ffprobe = findExecutable(extracted, "ffprobe")
            ?: throw IllegalStateException("组件包里没有 ffprobe")
        // 只保留两个二进制，避免把整包 LICENSE/文档塞进执行目录
        val binDir = File(staging, "bin").apply { mkdirs() }
        ffmpeg.copyTo(File(binDir, "ffmpeg"), overwrite = true)
        ffprobe.copyTo(File(binDir, "ffprobe"), overwrite = true)
        _state.value = _state.value.copy(progress = 0.62f, message = "正在安装到执行环境…")
        val result = runShell(installScript(binDir.absolutePath))
        if (!result.ok || !result.output.contains(SELF_TEST_MARK)) {
            throw IllegalStateException(result.output.ifBlank { "安装命令没有返回结果" }.take(1200))
        }
        val version = result.output.lineSequence().firstOrNull { it.startsWith("ffmpeg version") }
            ?.removePrefix("ffmpeg version ")?.substringBefore(' ') ?: "已安装"
        settings.ffmpegCreatorVersion = version
        _state.value = State(
            status = Status.READY,
            version = version,
            message = "已就绪，可使用 ffmpeg / ffprobe",
            installedBytes = installedBytes(),
        )
        staging.deleteRecursively()
        AppLog.info("component", "FFmpeg 创作者组件已就绪：$version")
        return true
    }

    private fun findExecutable(root: File, name: String): File? {
        val direct = File(root, name)
        if (direct.isFile) return direct
        return root.walkTopDown().firstOrNull { it.isFile && it.name == name }
    }

    private fun installScript(stagingPath: String): String {
        val q = "'$stagingPath'"
        return """
            ROOT=$ROOT
            V=${'$'}ROOT/opt/ffmpeg/current
            mkdir -p "${'$'}ROOT/opt/ffmpeg" "${'$'}ROOT/bin" || exit 1
            rm -rf "${'$'}V.new"; mkdir -p "${'$'}V.new" || exit 2
            cp $q/ffmpeg $q/ffprobe "${'$'}V.new/" || { echo "COPY_FAIL"; exit 3; }
            chmod 755 "${'$'}V.new/ffmpeg" "${'$'}V.new/ffprobe" || { echo "CHMOD_FAIL"; exit 4; }
            if ! "${'$'}V.new/ffmpeg" -version >/dev/null 2>&1; then
              echo "FFMPEG_FAIL"; rm -rf "${'$'}V.new"; exit 5
            fi
            if ! "${'$'}V.new/ffprobe" -version >/dev/null 2>&1; then
              echo "FFPROBE_FAIL"; rm -rf "${'$'}V.new"; exit 6
            fi
            rm -rf "${'$'}V"; mv "${'$'}V.new" "${'$'}V" || { echo "MOVE_FAIL"; exit 7; }
            ln -sfn "${'$'}V/ffmpeg" "${'$'}ROOT/bin/ffmpeg"
            ln -sfn "${'$'}V/ffprobe" "${'$'}ROOT/bin/ffprobe"
            "${'$'}ROOT/bin/ffmpeg" -version 2>&1 | head -n 1
            echo "$SELF_TEST_MARK"
            exit 0
        """.trimIndent()
    }

    private suspend fun runShell(command: String): ShellResult = withContext(Dispatchers.IO) {
        val raw = if (RootShell.available == true) {
            RootShell.exec(command, 300)
        } else {
            val svc = shizukuManager.shellService
                ?: return@withContext ShellResult(false, "执行通道未就绪")
            runCatching { svc.exec(command) }
                .getOrElse { "EXCEPTION: ${it.message}" }
        }
        val ok = !raw.startsWith("ERROR(") && !raw.startsWith("EXCEPTION:")
        ShellResult(ok, raw)
    }

    private suspend fun installedBytes(): Long = withContext(Dispatchers.IO) {
        val r = runShell("du -sk $ROOT/opt/ffmpeg 2>/dev/null")
        r.output.lineSequence().firstOrNull()?.trim()?.substringBefore('\t')?.toLongOrNull()
            ?.let { it * 1024L } ?: 0L
    }

    private fun executionBlocker(): Pair<Status, String>? {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            return Status.ERROR to "当前设备不是 arm64，FFmpeg 组件不可用"
        }
        if (RootShell.ensureDetected() || shizukuManager.shellService != null) return null
        runCatching { shizukuManager.retryBind() }
        if (shizukuManager.shellService != null) return null
        return Status.NEED_SHELL to "需要先启用执行通道（Root 或 Shizuku），组件才能安装到可执行目录"
    }

    private fun freeBytes(): Long = runCatching {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val path = if (downloads.exists()) downloads.absolutePath else context.filesDir.absolutePath
        StatFs(path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    private fun stagingDir(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "PhoneAgent/components/ffmpeg")
    }

    private data class ShellResult(val ok: Boolean, val output: String)

    companion object {
        private const val ROOT = "/data/local/tmp/phoneagent"
        private const val SELF_TEST_MARK = "PHONEAGENT_FFMPEG_OK"
        private const val MIN_FREE_BYTES = 160L * 1024 * 1024
        private const val MAX_UNCOMPRESSED_BYTES = 200L * 1024 * 1024
        private val FFMPEG_REF = Regex("""(?i)(^|[\s;&|])(ffmpeg|ffprobe)(\s|$)""")
    }
}
