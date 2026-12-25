package com.starpet.floating

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed class AiResult {
    data class Success(val reply: String, val httpCode: Int) : AiResult()
    data class Error(val message: String, val httpCode: Int? = null) : AiResult()
}

object AiClient {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(115, TimeUnit.SECONDS)
            .build()
    }

    private fun normalizeEndpoint(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith("/chat/completions")) {
            trimmed
        } else if (trimmed.endsWith("/v1")) {
            "$trimmed/chat/completions"
        } else if (!trimmed.contains("/chat/completions")) {
            // Keep explicit custom URLs that already contain a full path; append for bare hosts
            val pathPart = trimmed.substringAfter("://", trimmed)
            if (!pathPart.contains('/')) "$trimmed/v1/chat/completions" else trimmed
        } else {
            trimmed
        }
    }

    suspend fun testConnection(config: AiConfig): AiResult {
        val testMessages = listOf(
            ChatMessage(role = "user", content = "你好，请简短回复OK。")
        )
        return chatCompletion(
            config = config,
            history = testMessages,
            maxTokens = 32
        )
    }

    suspend fun chatCompletion(
        config: AiConfig,
        history: List<ChatMessage>,
        maxTokens: Int? = null
    ): AiResult = withContext(Dispatchers.IO) {
        val endpoint = normalizeEndpoint(config.baseUrl)
        if (endpoint.isBlank()) {
            return@withContext AiResult.Error("请先填写 Base URL")
        }
        if (config.apiKey.isBlank()) {
            return@withContext AiResult.Error("请先填写 API Key")
        }
        if (config.model.isBlank()) {
            return@withContext AiResult.Error("请先填写 Model 名称")
        }

        val payload = JSONObject().apply {
            put("model", config.model.trim())
            put("stream", false)
            if (maxTokens != null) {
                put("max_tokens", maxTokens)
            }
            val msgArray = JSONArray()
            if (config.systemPrompt.isNotBlank()) {
                msgArray.put(JSONObject().apply {
                    put("role", "system")
                    put("content", config.systemPrompt.trim())
                })
            }
            // Keep only valid user/assistant turns, at most last 6 rounds (12 messages)
            val validTurns = history
                .filter { !it.isPending && (it.role == "user" || it.role == "assistant") }
                .takeLast(12)
            validTurns.forEach { msg ->
                msgArray.put(JSONObject().apply {
                    put("role", msg.role)
                    put("content", msg.content)
                })
            }
            put("messages", msgArray)
        }

        val request = try {
            Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        } catch (e: IllegalArgumentException) {
            return@withContext AiResult.Error("URL 格式无效：${e.message}")
        }

        executeCall(request)
    }

    private suspend fun executeCall(request: Request): AiResult =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    val msg = if (call.isCanceled()) {
                        "请求已取消"
                    } else {
                        "网络请求失败：${e.localizedMessage ?: e.javaClass.simpleName}"
                    }
                    cont.resume(AiResult.Error(msg))
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!cont.isActive) {
                        response.close()
                        return
                    }
                    response.use { resp ->
                        val code = resp.code
                        val rawBody = try {
                            resp.body?.string().orEmpty()
                        } catch (e: Exception) {
                            ""
                        }

                        if (!resp.isSuccessful) {
                            val detail = extractErrorDetail(rawBody)
                            val errText = if (detail.isNotBlank()) {
                                "HTTP $code：$detail"
                            } else {
                                "HTTP $code：${resp.message.ifBlank { "请求失败" }}"
                            }
                            cont.resume(AiResult.Error(errText, httpCode = code))
                            return
                        }

                        val parsed = extractReplyText(rawBody)
                        if (parsed.isBlank()) {
                            cont.resume(AiResult.Error("HTTP $code：返回内容为空或格式无法解析", httpCode = code))
                        } else {
                            cont.resume(AiResult.Success(reply = parsed, httpCode = code))
                        }
                    }
                }
            })
        }

    private fun extractErrorDetail(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val root = JSONObject(rawBody)
            val errObj = root.optJSONObject("error")
            val msg = errObj?.optString("message").orEmpty()
                .ifBlank { root.optString("message").orEmpty() }
                .ifBlank { root.optString("msg").orEmpty() }
            if (msg.isNotBlank()) msg else rawBody.take(160)
        } catch (_: Exception) {
            rawBody.take(160)
        }
    }

    private fun extractReplyText(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val root = JSONObject(rawBody)
            val choices = root.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""
            val content = message.optString("content", "").trim()
            if (content.isNotEmpty() && content != "null") {
                return content
            }
            val reasoning = message.optString("reasoning_content", "").trim()
            if (reasoning.isNotEmpty() && reasoning != "null") {
                return reasoning
            }
            ""
        } catch (_: Exception) {
            ""
        }
    }
}
