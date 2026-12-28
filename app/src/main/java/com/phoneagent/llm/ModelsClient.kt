package com.phoneagent.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 模型信息（/models 接口返回）。 */
data class ModelInfo(
    val id: String,
    val ownedBy: String? = null,
    /** 服务端返回的上下文长度（vLLM 的 max_model_len、llama.cpp 的 meta.n_ctx_train 等）。 */
    val contextLength: Int? = null,
)

/**
 * 调用 OpenAI 兼容协议的 GET /models 接口，拉取当前 API Key 可用的模型列表。
 * 用于设置页：填完 Base URL + API Key 后一键获取可选模型。
 *
 * 本地服务（MLC-LLM / Ollama / LM Studio）通常不校验 API Key，因此 key 允许为空。
 */
class ModelsClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun listModels(baseUrl: String, apiKey: String): List<ModelInfo> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) throw IllegalStateException("请先填写 Base URL")
        val base = EndpointGuard.requireAllowed(baseUrl)

        val request = Request.Builder()
            .url("$base/models")
            .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
            .get()
            .build()

        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string()?.take(300).orEmpty()
                    throw IllegalStateException(EndpointGuard.describeHttpError(resp.code, errBody, base))
                }
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val data = root["data"]?.jsonArray ?: return@withContext emptyList()
                data.mapNotNull { el ->
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    ModelInfo(
                        id = id,
                        ownedBy = obj["owned_by"]?.jsonPrimitive?.contentOrNull,
                        contextLength = obj.contextLength(),
                    )
                }.sortedBy { it.id }
            }
        } catch (e: IOException) {
            throw IllegalStateException(EndpointGuard.describe(e, base), e)
        } catch (e: IllegalStateException) {
            throw e
        }
    }

    /**
     * 测试模型：向 /chat/completions 发一条极小的非流式请求（"你好"，max_tokens=32）。
     * HTTP 200 即视为连通成功（部分仅思考模型可能不返回正文）；失败抛带中文说明的异常。
     */
    suspend fun testModel(baseUrl: String, apiKey: String, model: String): String = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) throw IllegalStateException("请先填写 Base URL")
        if (model.isBlank()) throw IllegalStateException("请先填写模型名")
        val base = EndpointGuard.requireAllowed(baseUrl)

        val payload = buildJsonObject {
            put("model", model)
            put("stream", false)
            put("max_tokens", 32)
            put(
                "messages",
                buildJsonArray {
                    add(buildJsonObject { put("role", "user"); put("content", "你好") })
                },
            )
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val request = Request.Builder()
            .url("$base/chat/completions")
            .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
            .post(payload)
            .build()

        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string()?.take(300).orEmpty()
                    throw IllegalStateException(EndpointGuard.describeHttpError(resp.code, errBody, base))
                }
                val body = resp.body?.string().orEmpty()
                val reply = runCatching {
                    json.parseToJsonElement(body).jsonObject["choices"]
                        ?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("message")?.jsonObject
                        ?.get("content")?.jsonPrimitive?.contentOrNull
                }.getOrNull()?.trim().orEmpty()
                if (reply.isNotBlank()) "连接成功 · 模型回复：${reply.take(60)}"
                else "连接成功 · 模型已响应（HTTP 200）"
            }
        } catch (e: IOException) {
            throw IllegalStateException(EndpointGuard.describe(e, base), e)
        } catch (e: IllegalStateException) {
            throw e
        }
    }

    /**
     * 不同服务端把上下文长度放在不同字段：
     * vLLM → max_model_len；llama.cpp → meta.n_ctx_train；部分网关 → context_length / context_window。
     */
    private fun JsonObject.contextLength(): Int? {
        val direct = listOf("max_model_len", "context_length", "context_window", "n_ctx", "max_context_length")
        for (key in direct) {
            this[key]?.jsonPrimitive?.intOrNull?.let { if (it > 0) return it }
        }
        val meta = this["meta"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: return null
        for (key in listOf("n_ctx_train", "n_ctx", "context_length")) {
            meta[key]?.jsonPrimitive?.intOrNull?.let { if (it > 0) return it }
        }
        return null
    }
}
