package com.deepseek.screentranslator.core.translate

import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.ChatMessage
import com.deepseek.screentranslator.core.model.GlossaryEntry
import com.deepseek.screentranslator.core.model.OcrBlock
import com.deepseek.screentranslator.core.model.TargetLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class BatchTranslationItem(
    val id: Int,
    val t: String
)

@Serializable
data class BatchTranslationPayload(
    val items: List<BatchTranslationItem>
)

/**
 * DeepSeek 协议报文构造与解析器（纯 Kotlin，便于直接单测）。
 *
 * 严格遵循以下低延迟与省流避坑规范：
 * 1. 显式传入 `"thinking": {"type": "disabled"}` 关闭思考模式；
 * 2. System Prompt 保持字节级完全一致（不含时间戳/随机数/动态坐标），自动命中 DeepSeek 前缀缓存；
 * 3. 单次批量 JSON 协议翻译全部文本块，杜绝单行并发轰炸。
 */
object DeepSeekProtocol {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    /**
     * 面向前缀缓存优化的固定 System Prompt（批量原位翻译模式）。
     */
    fun buildFixedSystemPrompt(
        targetLang: TargetLanguage,
        glossary: List<GlossaryEntry> = emptyList()
    ): String {
        val base = """
你是一个专业的实时屏幕与游戏本地化翻译引擎。
任务：将用户提供的 JSON 数组中每个对象的 "t" 字段准确、自然地翻译为${targetLang.promptName}。
规则：
1. 严格保持 JSON 输出格式：{"items":[{"id":0,"t":"译文"}]}，id 必须与输入一一对应，不可增删条目。
2. 译文需简练、符合屏幕 UI 或对话语境，长度尽量贴近原文以便排版。
3. 严禁输出任何解释、寒暄、注释或 Markdown 标记，仅输出合法 JSON 对象。
        """.trimIndent()

        val validGlossary = glossary.filter { it.source.isNotBlank() && it.target.isNotBlank() }
        if (validGlossary.isEmpty()) return base

        val glossarySection = validGlossary.joinToString("\n") { "- ${it.source.trim()} -> ${it.target.trim()}" }
        return "$base\n术语表（请严格遵循以下专有名词译法）：\n$glossarySection"
    }

    /**
     * 面向单区域 SSE 流式字幕模式的固定 System Prompt。
     */
    fun buildFixedStreamSystemPrompt(
        targetLang: TargetLanguage,
        glossary: List<GlossaryEntry> = emptyList()
    ): String {
        val base = """
你是一个专业的实时屏幕与游戏字幕翻译引擎。
任务：将用户提供的屏幕台词准确、自然、简练地翻译为${targetLang.promptName}。
规则：仅直接输出译文本身，严禁输出任何解释、寒暄、引号或 Markdown 标记。
        """.trimIndent()

        val validGlossary = glossary.filter { it.source.isNotBlank() && it.target.isNotBlank() }
        if (validGlossary.isEmpty()) return base

        val glossarySection = validGlossary.joinToString("\n") { "- ${it.source.trim()} -> ${it.target.trim()}" }
        return "$base\n术语表：\n$glossarySection"
    }

    /**
     * 构造批量 JSON 翻译请求体。
     */
    fun buildBatchRequestJson(
        blocks: List<OcrBlock>,
        config: AppConfig,
        contextWindow: List<ChatMessage> = emptyList()
    ): String {
        val inputPayload = BatchTranslationPayload(
            items = blocks.map { BatchTranslationItem(id = it.id, t = it.text) }
        )
        val batchInputJson = json.encodeToString(inputPayload)

        val requestObj: JsonObject = buildJsonObject {
            put("model", config.modelName.ifBlank { AppConfig.DEFAULT_MODEL_NAME })
            putJsonObject("thinking") {
                put("type", "disabled")
            }
            put("temperature", 0.3)
            putJsonObject("response_format") {
                put("type", "json_object")
            }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", buildFixedSystemPrompt(config.targetLanguage, config.glossary))
                }
                contextWindow.forEach { msg ->
                    addJsonObject {
                        put("role", msg.role)
                        put("content", msg.content)
                    }
                }
                addJsonObject {
                    put("role", "user")
                    put("content", batchInputJson)
                }
            }
        }
        return requestObj.toString()
    }

    /**
     * 构造 SSE 流式字幕请求体。
     */
    fun buildStreamRequestJson(
        sourceText: String,
        config: AppConfig,
        contextWindow: List<ChatMessage> = emptyList()
    ): String {
        val requestObj: JsonObject = buildJsonObject {
            put("model", config.modelName.ifBlank { AppConfig.DEFAULT_MODEL_NAME })
            putJsonObject("thinking") {
                put("type", "disabled")
            }
            put("temperature", 0.3)
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", buildFixedStreamSystemPrompt(config.targetLanguage, config.glossary))
                }
                contextWindow.forEach { msg ->
                    addJsonObject {
                        put("role", msg.role)
                        put("content", msg.content)
                    }
                }
                addJsonObject {
                    put("role", "user")
                    put("content", sourceText)
                }
            }
        }
        return requestObj.toString()
    }

    /**
     * 从 OpenAI/DeepSeek 标准 chat/completions 响应中提取 assistant content 并解析批量译文。
     */
    fun parseCompletionResponse(rawResponseBody: String): Map<Int, String> {
        val root = json.parseToJsonElement(rawResponseBody).jsonObject
        val choices = root["choices"]?.jsonArray
            ?: throw TranslationException.ApiError("响应缺少 choices 字段")
        val firstChoice = choices.firstOrNull()?.jsonObject
            ?: throw TranslationException.ApiError("响应 choices 为空")
        val content = firstChoice["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            ?: throw TranslationException.ApiError("响应缺少 message.content")
        return parseBatchContentJson(content)
    }

    /**
     * 解析模型返回的 `{"items":[{"id":0,"t":"译文"}]}` JSON 字符串（容错去除意外包裹的 Markdown 代码块）。
     */
    fun parseBatchContentJson(content: String): Map<Int, String> {
        val sanitized = stripMarkdownCodeFence(content)
        val payload = runCatching {
            json.decodeFromString<BatchTranslationPayload>(sanitized)
        }.getOrElse { err ->
            throw TranslationException.ApiError("批量译文 JSON 解析失败: ${err.message}", err)
        }
        return payload.items.associate { it.id to it.t.trim() }
    }

    /**
     * 解析单条 SSE `data:` JSON，提取 `choices[0].delta.content`。
     */
    fun parseSseDelta(dataLine: String): String? {
        if (dataLine.isBlank() || dataLine == "[DONE]") return null
        return runCatching {
            val root = json.parseToJsonElement(dataLine).jsonObject
            val choices = root["choices"]?.jsonArray ?: return null
            val delta = choices.firstOrNull()?.jsonObject?.get("delta")?.jsonObject ?: return null
            delta["content"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }

    fun resolveCompletionsUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.endsWith("/chat/completions")) return trimmed
        if (trimmed.endsWith("/v1")) return "$trimmed/chat/completions"
        return "$trimmed/chat/completions"
    }

    private fun stripMarkdownCodeFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val lines = trimmed.lines()
        if (lines.size < 2) return trimmed
        val bodyLines = lines.drop(1).let { list ->
            if (list.lastOrNull()?.trim()?.startsWith("```") == true) list.dropLast(1) else list
        }
        return bodyLines.joinToString("\n").trim()
    }
}

/**
 * DeepSeek API 翻译引擎实现（支持批量 JSON 原位模式 + SSE 流式字幕模式 + 滑动上下文窗口 + 旧请求自动取消）。
 */
class DeepSeekTranslator(
    private val client: OkHttpClient = defaultHttpClient()
) : TranslatorEngine {

    private val activeCall = AtomicReference<Call?>(null)
    private val activeEventSource = AtomicReference<EventSource?>(null)
    private val contextLock = Any()
    private val recentContext = ArrayDeque<ChatMessage>()

    override suspend fun translateBatch(
        blocks: List<OcrBlock>,
        config: AppConfig
    ): Map<Int, String> = withContext(Dispatchers.IO) {
        if (blocks.isEmpty()) return@withContext emptyMap()
        if (config.apiKey.isBlank()) {
            throw TranslationException.InvalidApiKey("请先在设置页填写 DeepSeek API Key")
        }

        // 新一帧请求到达时立刻取消未完成的旧请求，防止旧译文覆盖新画面
        cancelCurrent()

        val snapshotContext = getContextSnapshot(config.contextWindowTurns)
        val requestJson = DeepSeekProtocol.buildBatchRequestJson(blocks, config, snapshotContext)
        val url = DeepSeekProtocol.resolveCompletionsUrl(config.baseUrl)

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = client.newCall(request)
        activeCall.set(call)

        try {
            call.execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw mapHttpError(response.code, bodyStr)
                }
                val resultMap = DeepSeekProtocol.parseCompletionResponse(bodyStr)

                // 记录滑动窗口上下文（用户原文 JSON + 模型译文 JSON）
                if (config.contextWindowTurns > 0 && resultMap.isNotEmpty()) {
                    val userPayload = DeepSeekProtocol.json.encodeToString(
                        BatchTranslationPayload(blocks.map { BatchTranslationItem(it.id, it.text) })
                    )
                    val assistantPayload = DeepSeekProtocol.json.encodeToString(
                        BatchTranslationPayload(resultMap.entries.map { BatchTranslationItem(it.key, it.value) })
                    )
                    appendContextTurn(userPayload, assistantPayload, config.contextWindowTurns)
                }
                resultMap
            }
        } catch (e: TranslationException) {
            throw e
        } catch (e: IOException) {
            throw TranslationException.ApiError("网络请求中断或超时: ${e.message}", e)
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    override suspend fun translateStream(
        text: String,
        config: AppConfig,
        onDelta: (accumulatedText: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext ""
        if (config.apiKey.isBlank()) {
            throw TranslationException.InvalidApiKey("请先在设置页填写 DeepSeek API Key")
        }

        cancelCurrent()

        val snapshotContext = getContextSnapshot(config.contextWindowTurns)
        val requestJson = DeepSeekProtocol.buildStreamRequestJson(text, config, snapshotContext)
        val url = DeepSeekProtocol.resolveCompletionsUrl(config.baseUrl)

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        suspendCancellableCoroutine { continuation ->
            val buffer = StringBuilder()
            val factory = EventSources.createFactory(client)
            val listener = object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    if (data == "[DONE]") {
                        val finalText = buffer.toString().trim()
                        if (config.contextWindowTurns > 0 && finalText.isNotEmpty()) {
                            appendContextTurn(text, finalText, config.contextWindowTurns)
                        }
                        activeEventSource.compareAndSet(eventSource, null)
                        if (continuation.isActive) {
                            continuation.resume(finalText)
                        }
                        return
                    }
                    val delta = DeepSeekProtocol.parseSseDelta(data)
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        onDelta(buffer.toString())
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    activeEventSource.compareAndSet(eventSource, null)
                    if (continuation.isActive) {
                        val finalText = buffer.toString().trim()
                        if (config.contextWindowTurns > 0 && finalText.isNotEmpty()) {
                            appendContextTurn(text, finalText, config.contextWindowTurns)
                        }
                        continuation.resume(finalText)
                    }
                }

                override fun onFailure(
                    eventSource: EventSource,
                    t: Throwable?,
                    response: Response?
                ) {
                    activeEventSource.compareAndSet(eventSource, null)
                    if (!continuation.isActive) return
                    val exception = if (response != null && !response.isSuccessful) {
                        val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        mapHttpError(response.code, errBody)
                    } else {
                        TranslationException.ApiError("SSE 流式翻译失败: ${t?.message ?: "连接中断"}", t)
                    }
                    continuation.resumeWithException(exception)
                }
            }

            val eventSource = factory.newEventSource(request, listener)
            activeEventSource.set(eventSource)

            continuation.invokeOnCancellation {
                eventSource.cancel()
                activeEventSource.compareAndSet(eventSource, null)
            }
        }
    }

    override fun cancelCurrent() {
        activeCall.getAndSet(null)?.cancel()
        activeEventSource.getAndSet(null)?.cancel()
    }

    override fun clearContext() {
        synchronized(contextLock) {
            recentContext.clear()
        }
    }

    private fun getContextSnapshot(maxTurns: Int): List<ChatMessage> {
        if (maxTurns <= 0) return emptyList()
        return synchronized(contextLock) {
            val maxMessages = maxTurns * 2
            val all = recentContext.toList()
            if (all.size <= maxMessages) all else all.takeLast(maxMessages)
        }
    }

    private fun appendContextTurn(userContent: String, assistantContent: String, maxTurns: Int) {
        synchronized(contextLock) {
            recentContext.addLast(ChatMessage(role = "user", content = userContent))
            recentContext.addLast(ChatMessage(role = "assistant", content = assistantContent))
            val maxMessages = maxTurns.coerceIn(1, 5) * 2
            while (recentContext.size > maxMessages) {
                recentContext.removeFirst()
            }
        }
    }

    private fun mapHttpError(code: Int, body: String): TranslationException {
        return when (code) {
            401 -> TranslationException.InvalidApiKey()
            402 -> TranslationException.InsufficientBalance()
            429 -> TranslationException.RateLimited()
            else -> TranslationException.ApiError("API 请求失败 (HTTP $code): ${body.take(180)}")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
