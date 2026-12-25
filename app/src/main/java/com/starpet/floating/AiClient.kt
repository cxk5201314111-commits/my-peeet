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
        return when {
            trimmed.endsWith("/chat/completions") -> trimmed
            trimmed.endsWith("/v1") || trimmed.endsWith("/openai") -> "$trimmed/chat/completions"
            !trimmed.contains("/chat/completions") -> {
                val pathPart = trimmed.substringAfter("://", trimmed)
                if (!pathPart.contains('/')) "$trimmed/v1/chat/completions" else trimmed
            }
            else -> trimmed
        }
    }

    suspend fun testConnection(profile: ApiProfile): AiResult {
        val testMessages = listOf(
            ChatMessage(role = "user", content = "你好，请简短回复OK。")
        )
        return chatCompletion(
            profile = profile,
            history = testMessages,
            maxTokens = 32
        )
    }

    suspend fun chatCompletion(
        profile: ApiProfile,
        history: List<ChatMessage>,
        maxTokens: Int? = null
    ): AiResult = withContext(Dispatchers.IO) {
        val endpoint = normalizeEndpoint(profile.baseUrl)
        if (endpoint.isBlank()) {
            return@withContext AiResult.Error("请先填写 Base URL")
        }
        if (profile.apiKey.isBlank()) {
            return@withContext AiResult.Error("请先填写 API Key")
        }
        if (profile.model.isBlank()) {
            return@withContext AiResult.Error("请先填写 Model 名称")
        }

        // Keep only valid user/assistant turns, at most last 6 rounds (12 messages)
        val validTurns = history
            .filter { !it.isPending && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)

        val latestMsg = validTurns.lastOrNull()
        if (latestMsg != null && !latestMsg.imagePath.isNullOrBlank() && !profile.supportsVision) {
            return@withContext AiResult.Error(
                "当前档案「${profile.name}」未勾选支持看图，请切换为多模态档案或在接口库中勾选「支持看图」"
            )
        }

        // Only attach Base64 image data for the most recent image message when profile supports vision
        val latestImageMsgId = if (profile.supportsVision) {
            validTurns.lastOrNull { !it.imagePath.isNullOrBlank() }?.id
        } else {
            null
        }

        val payload = JSONObject().apply {
            put("model", profile.model.trim())
            put("stream", false)
            if (maxTokens != null) {
                put("max_tokens", maxTokens)
            }
            val msgArray = JSONArray()
            if (profile.systemPrompt.isNotBlank()) {
                msgArray.put(JSONObject().apply {
                    put("role", "system")
                    put("content", profile.systemPrompt.trim())
                })
            }

            validTurns.forEach { msg ->
                val imgPath = msg.imagePath
                val attachImage = msg.role == "user" &&
                    !imgPath.isNullOrBlank() &&
                    msg.id == latestImageMsgId &&
                    profile.supportsVision

                if (attachImage) {
                    val dataUrl = ImageUtils.encodeFileToBase64DataUrl(imgPath!!)
                    if (dataUrl == null) {
                        if (msg.id == latestMsg?.id) {
                            return@withContext AiResult.Error("读取图片缓存失败，请重新截屏或选择图片")
                        }
                        msgArray.put(JSONObject().apply {
                            put("role", msg.role)
                            put("content", "[图片] ${msg.content}")
                        })
                    } else {
                        val contentArray = JSONArray().apply {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", msg.content.ifBlank { "请查看这张图片并回答问题。" })
                            })
                            put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply {
                                    put("url", dataUrl)
                                })
                            })
                        }
                        msgArray.put(JSONObject().apply {
                            put("role", msg.role)
                            put("content", contentArray)
                        })
                    }
                } else {
                    val textContent = if (!imgPath.isNullOrBlank()) {
                        "[已附图片] ${msg.content}"
                    } else {
                        msg.content
                    }
                    msgArray.put(JSONObject().apply {
                        put("role", msg.role)
                        put("content", textContent)
                    })
                }
            }
            put("messages", msgArray)
        }

        val request = try {
            Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${profile.apiKey.trim()}")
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
                        } catch (_: Exception) {
                            ""
                        }

                        if (!resp.isSuccessful) {
                            val detail = extractErrorDetail(rawBody)
                            val hint = when (code) {
                                400 -> "（若是发图提问，请检查该模型是否支持看图）"
                                401 -> "（请检查 API Key 是否正确或含多余空格）"
                                402 -> "（账号余额不足或免费额度已用完）"
                                404 -> "（请检查 Base URL 或 Model 名称）"
                                429 -> "（请求过于频繁或触发限流，请稍后再试）"
                                else -> ""
                            }
                            val errText = if (detail.isNotBlank()) {
                                "HTTP $code：$detail$hint"
                            } else {
                                "HTTP $code：${resp.message.ifBlank { "请求失败" }}$hint"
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
            if (msg.isNotBlank()) msg else rawBody.take(180)
        } catch (_: Exception) {
            rawBody.take(180)
        }
    }

    private fun extractReplyText(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val root = JSONObject(rawBody)
            val choices = root.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""

            // Handle both String content and OpenAI content block arrays
            val contentObj = message.opt("content")
            val contentText = when (contentObj) {
                is String -> contentObj.trim()
                is JSONArray -> {
                    buildString {
                        for (i in 0 until contentObj.length()) {
                            val part = contentObj.optJSONObject(i) ?: continue
                            val partText = part.optString("text", "")
                            if (partText.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append(partText)
                            }
                        }
                    }.trim()
                }
                else -> ""
            }
            if (contentText.isNotEmpty() && contentText != "null") {
                return contentText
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
