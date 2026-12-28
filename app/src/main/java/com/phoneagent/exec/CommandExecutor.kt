package com.phoneagent.exec

import com.phoneagent.tools.ParsedCommand

/** 执行结果。 */
data class ExecResult(
    val ok: Boolean,
    val output: String,
    val error: String? = null,
)

/** 命令执行器接口：消费标准化指令，返回执行结果。 */
interface CommandExecutor {
    /** 执行层是否就绪（Shizuku 是否已激活）。 */
    val isReady: Boolean

    /**
     * 执行一条指令。
     * @param onProgress 本次调用的下载/长任务进度回调（percent 0-100，-1 未知总量）。
     *   按调用传参而非共享字段，避免跨会话并发时互相覆盖回调。
     */
    suspend fun execute(
        command: ParsedCommand,
        onProgress: ((percent: Int, bytes: Long) -> Unit)? = null,
    ): ExecResult
}
