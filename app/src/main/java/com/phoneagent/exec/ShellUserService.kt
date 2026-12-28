package com.phoneagent.exec

/**
 * Shell 执行服务（Shizuku UserService）：
 *
 * 注意：Shizuku UserService 与普通 Bound Service 不同——
 * 类本身必须直接实现 IBinder（继承 AIDL Stub），Shizuku 会把实例直接当作 Binder 使用，
 * 而不是调用 onBind()。因此这里不继承 android.app.Service。
 *
 * 运行在 Shizuku 启动的独立进程（shell UID），可执行 pm/am/screencap 等命令。
 */
class ShellUserService : IShellService.Stub() {

    /**
     * Binder 事务缓冲区上限约 1MB，超过会 TransactionFailed。
     * 设 50 万字符（ASCII 约 500KB / 中文约 1.5MB），已是安全上限。
     * 更大输出应在命令端用 head/tail 分页，而非拉大此值。
     */
    private val maxOutputChars = 500000

    /** 单条命令最长执行时间：超时强杀，避免挂起命令永久占死 Binder 线程。 */
    private val timeoutMs = 120_000L

    override fun exec(command: String): String {
        return try {
            // 合并 stderr 到 stdout：避免"先读满 stdout 再读 stderr"时
            // stderr 写满管道缓冲导致进程阻塞、读端死锁。
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()

            val sb = StringBuilder()
            var truncated = false
            // 独立线程读输出：边读边截断，超上限后继续排空管道（丢弃），
            // 既不让进程因管道写满而阻塞，也不把超大输出全量堆进内存。
            val reader = Thread {
                process.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        if (!truncated) {
                            if (sb.length + n > maxOutputChars) {
                                sb.append(buf, 0, maxOutputChars - sb.length)
                                truncated = true
                            } else {
                                sb.append(buf, 0, n)
                            }
                        }
                    }
                }
            }
            reader.isDaemon = true
            reader.start()

            val finished = process.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(1500)
                return "ERROR(timeout): 命令超过 ${timeoutMs / 1000}s 未结束，已强制终止\n$sb"
            }
            reader.join(1500)
            val code = process.exitValue()
            val raw = if (code == 0) sb.toString() else "ERROR($code): $sb"
            if (truncated) {
                raw + "\n... [输出已截断，超过 $maxOutputChars 字符]"
            } else {
                raw
            }
        } catch (e: Exception) {
            "EXCEPTION: ${e.message}"
        }
    }
}