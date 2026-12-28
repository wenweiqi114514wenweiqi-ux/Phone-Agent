package com.phoneagent.llm

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Base URL 规范化 + 明文 HTTP 策略 + 网络错误翻译。
 *
 * 平台层（network_security_config.xml）为了支持任意局域网 IP 放开了 cleartext，
 * 安全边界改由这里执行：http:// 只允许本机 / 内网地址，公网必须 https://。
 */
object EndpointGuard {

    /** 本地模型服务的默认超时提示里要用到的端口。 */
    private val KNOWN_LOCAL_SUFFIXES = listOf(".local", ".lan", ".internal", ".home")

    /**
     * 规范化用户输入的 Base URL：
     * - 去掉首尾空白与末尾斜杠
     * - 没写协议时补 http://（本地服务最常见）
     * - 误粘完整端点（/v1/chat/completions）时退回到 /v1
     */
    fun normalize(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return s
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        s = s.trimEnd('/')
        for (suffix in listOf("/chat/completions", "/completions", "/models")) {
            if (s.endsWith(suffix, ignoreCase = true)) {
                s = s.dropLast(suffix.length).trimEnd('/')
                break
            }
        }
        return s
    }

    fun parse(raw: String): HttpUrl? = normalize(raw).toHttpUrlOrNull()

    /** 是否是本机 / 内网地址（允许明文 http 的范围）。 */
    fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase().removeSurrounding("[", "]")
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1" || h == "0.0.0.0") return true
        if (KNOWN_LOCAL_SUFFIXES.any { h.endsWith(it) }) return true
        // IPv6：ula(fc00::/7) 与链路本地(fe80::/10)
        if (h.contains(':')) return h.startsWith("fe80") || h.startsWith("fc") || h.startsWith("fd")
        // 单段主机名（如 nas、macbook）通常是局域网设备名
        if (!h.contains('.')) return true
        val nums = h.split('.').map { it.toIntOrNull() ?: return false }
        if (nums.size != 4 || nums.any { it !in 0..255 }) return false
        return when {
            nums[0] == 10 -> true
            nums[0] == 127 -> true
            nums[0] == 192 && nums[1] == 168 -> true
            nums[0] == 172 && nums[1] in 16..31 -> true
            // 链路本地（169.254/16）与 Tailscale / CGNAT（100.64/10）
            nums[0] == 169 && nums[1] == 254 -> true
            nums[0] == 100 && nums[1] in 64..127 -> true
            else -> false
        }
    }

    /**
     * 校验并返回规范化后的 Base URL；不合法时抛出带中文说明的异常。
     * 公网地址强制 https，避免 API Key 与对话内容明文上网。
     */
    fun requireAllowed(raw: String): String {
        val normalized = normalize(raw)
        val url = normalized.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Base URL 格式不对：$raw（示例：http://192.168.1.5:9090/v1）")
        if (url.scheme == "http" && !isPrivateHost(url.host)) {
            throw IllegalArgumentException(
                "安全限制：只能对本机 / 局域网地址使用 http://（当前是 ${url.host}）。" +
                    "公网服务请改用 https://。"
            )
        }
        return normalized
    }

    /** 是否是本地 / 内网端点（UI 用来决定提示文案）。 */
    fun isLocalEndpoint(raw: String): Boolean {
        val host = parse(raw)?.host ?: return false
        return isPrivateHost(host)
    }

    /** 把 OkHttp 的底层异常翻译成用户能照做的中文提示。 */
    fun describe(t: Throwable, baseUrl: String): String {
        val url = parse(baseUrl)
        val host = url?.host
        val port = url?.port
        val target = when {
            host.isNullOrBlank() -> baseUrl
            port != null && port > 0 && port != HttpUrl.defaultPort(url.scheme) -> "$host:$port"
            else -> host
        }
        val msg = t.message.orEmpty()

        return when {
            t is LlmHttpException -> msg
            msg.contains("CLEARTEXT", ignoreCase = true) ->
                "系统拦截了明文 HTTP（$target）。请安装包含内网明文支持的新版本；或给服务配置 https。"
            t is UnknownHostException ->
                "解析不到主机「${host ?: baseUrl}」。检查地址拼写，以及手机是否连在同一个 Wi-Fi。"
            t is SocketTimeoutException ->
                "连接 $target 超时。逐项检查：① 手机与电脑在同一 Wi-Fi / 热点；" +
                    "② 服务用 --host 0.0.0.0 启动（只监听 127.0.0.1 时手机连不上）；" +
                    "③ 电脑防火墙放行 ${port ?: "服务"} 端口。"
            t is ConnectException || t is NoRouteToHostException ->
                "连不上 $target（连接被拒绝 / 网络不可达）。确认服务已启动、端口没写错、防火墙已放行。"
            t is SSLException ->
                "HTTPS 握手失败：$msg。内网服务一般没有证书，可直接用 http://。"
            else -> if (msg.isBlank()) t.javaClass.simpleName else msg
        }
    }

    /** HTTP 状态码 + 响应体 → 可读错误。 */
    fun describeHttpError(code: Int, body: String, baseUrl: String): String {
        val brief = body.replace(Regex("\\s+"), " ").trim().take(240)
        val lower = body.lowercase()
        return when {
            code == 401 || code == 403 ->
                "鉴权失败（HTTP $code）：检查 API Key 是否正确、是否与 Base URL 匹配" +
                    "（套餐专属 Key 必须配专属地址）；本地服务通常不校验，可以留空。原始信息：$brief"
            code == 404 ->
                "接口不存在（HTTP 404）：Base URL 一般要写到 /v1 结尾，" +
                    "例如 http://192.168.1.5:9090/v1。"
            lower.contains("not activated") ->
                "模型服务未开通（HTTP $code）：Key 和地址没问题，但所调用的模型还没开通。" +
                    "请到服务商控制台（如百炼「模型广场」）开通该模型，或把模型名改成已开通的模型。原始信息：$brief"
            code == 400 && (lower.contains("model not exist") || lower.contains("does not exist")) ->
                "模型名不存在（HTTP 400）：检查模型名拼写，或点「获取」从服务端列表里选。原始信息：$brief"
            code == 400 && (
                lower.contains("context") || lower.contains("too long") ||
                    lower.contains("max_tokens") || lower.contains("exceed") ||
                    lower.contains("length")
                ) ->
                "请求超出模型上下文（HTTP 400）：把「模型最大上下文」调小，" +
                    "本地小模型一般只有 2048–8192。原始信息：$brief"
            code == 400 && lower.contains("tool") ->
                "该服务不支持工具调用（function calling）。原始信息：$brief"
            code in 500..599 ->
                "模型服务内部出错（HTTP $code）：$brief"
            else -> "请求失败：HTTP $code $brief"
        }
    }
}

/** 带可读中文信息的 HTTP 失败；继承 IOException，保持与网络异常一致的语义。 */
class LlmHttpException(message: String, cause: Throwable? = null) : IOException(message, cause)
