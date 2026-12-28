package com.phoneagent.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 工具调用解析器：
 * 1. 把 LLM 的 tool_call / 命令文本解析为标准化指令（ParsedCommand）；
 * 2. 白名单与参数校验：只允许注册表内工具；参数按 schema 必填校验；
 * 3. 命令渲染：用参数渲染 commandTemplate，并阻断 shell 拼接字符注入。
 */
class ToolParser(
    private val registry: ToolRegistry,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * @param toolName 工具名（注册表内）
     * @param args     LLM 填写的参数（JsonObject）
     * @throws IllegalArgumentException 校验失败时抛出，由上层转成错误反馈
     */
    suspend fun parse(toolName: String, args: JsonObject): ParsedCommand {
        val tool = registry.byName(toolName)
            ?: throw IllegalArgumentException("未知工具: $toolName（不在注册表中）")

        if (!tool.enabled) {
            throw IllegalArgumentException("工具已被禁用: $toolName")
        }

        validateArgs(tool, args)
        return ParsedCommand(tool = tool, args = args)
    }

    /** 把 LLM 输出的命令文本块（回退协议）解析为指令，如 {"tool":"pm_uninstall","args":{...}}。 */
    suspend fun parseCommandText(text: String): ParsedCommand {
        val obj = try {
            json.parseToJsonElement(text.trim().trim('`')).jsonObject
        } catch (_: Exception) {
            throw IllegalArgumentException("命令文本格式无法解析: $text")
        }
        val name = obj["tool"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalArgumentException("命令文本缺少 tool 字段")
        val args = obj["args"]?.let {
            if (it is JsonObject) it else JsonObject(emptyMap())
        } ?: JsonObject(emptyMap())
        return parse(name, args)
    }

    /** 这些工具的"内容/命令"参数本身就要保留 shell 元字符（写文件内容、通用命令、HTTP body），不做转义。 */
    private val skipFilterTools = setOf("shell_exec", "file_write", "file_append", "http_post", "curl_exec")

    /** 即使在被跳过过滤的工具里，这些键仍是"内容/命令"本体，保留原样；其余键（路径/url 等）仍转义。 */
    private val rawContentKeys = setOf("command", "content", "body", "data")

    /**
     * 用参数渲染最终 shell 命令（执行层消费）。
     * 防注入改为"逐参数单引号转义"：单引号内所有元字符都是字面量，
     * 比黑名单删字符可靠（黑名单漏掉引号/空格/通配符时可被 breakout）。
     * 模板里若已用双引号包住 {key}，连双引号一起替换成转义后的单引号字面量，避免双重引号。
     */
    fun renderShell(tool: ToolDefinition, args: JsonObject): String {
        var template = tool.commandTemplate
            ?: throw IllegalArgumentException("工具 ${tool.name} 无命令模板，无法以 shell 方式执行")
        // 写文件 heredoc：固定分隔符可被内容里的同名行提前终止 → 换随机分隔符
        if (tool.name == "file_write" || tool.name == "file_append") {
            val delim = "PA_EOF_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
            template = template.replace("PHONEAGENT_EOF", delim)
        }
        val skipFilter = tool.name in skipFilterTools
        var result = template
        for ((key, value) in args) {
            val raw = value.jsonPrimitive.contentOrNull ?: ""
            val keepRaw = skipFilter && key in rawContentKeys
            val replacement = if (keepRaw) raw else com.phoneagent.exec.ShellQuote.quote(raw)
            // 先替换"双引号包住的占位符"，再替换裸占位符
            result = result.replace("\"{${key}}\"", replacement)
            result = result.replace("{${key}}", replacement)
        }
        return result
    }

    private fun validateArgs(tool: ToolDefinition, args: JsonObject) {
        val schema = tool.parameters
        val required = schema["required"]?.let {
            (it as? kotlinx.serialization.json.JsonArray)?.mapNotNull { el ->
                el.jsonPrimitive.contentOrNull
            }
        } ?: emptyList()

        required.forEach { key ->
            if (!args.containsKey(key)) {
                throw IllegalArgumentException("工具 ${tool.name} 缺少必填参数: $key")
            }
        }
        // 按 schema 的 type 做类型校验：number/integer 必须是数字，boolean 必须是布尔，string 必须是字符串
        val props = schema["properties"] as? JsonObject ?: return
        for ((key, value) in args) {
            val type = (props[key] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull ?: continue
            val prim = value as? kotlinx.serialization.json.JsonPrimitive ?: continue
            if (prim.isString) {
                if (type == "number" || type == "integer") {
                    if (prim.contentOrNull?.toDoubleOrNull() == null) {
                        throw IllegalArgumentException("工具 ${tool.name} 参数 $key 应为数字，实际：${prim.content}")
                    }
                } else if (type == "boolean") {
                    if (prim.contentOrNull !in setOf("true", "false")) {
                        throw IllegalArgumentException("工具 ${tool.name} 参数 $key 应为布尔，实际：${prim.content}")
                    }
                }
            } else {
                if (type == "string") {
                    throw IllegalArgumentException("工具 ${tool.name} 参数 $key 应为字符串")
                }
            }
        }
    }
}
