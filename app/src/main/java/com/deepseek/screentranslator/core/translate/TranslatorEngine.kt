package com.deepseek.screentranslator.core.translate

import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.OcrBlock

/**
 * 翻译引擎异常分级（用于 UI 明确提示用户与 429 指数退避）。
 */
sealed class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** HTTP 401：API Key 无效或未配置 */
    class InvalidApiKey(message: String = "API Key 无效，请在设置页检查密钥") : TranslationException(message)

    /** HTTP 402：账户余额不足 */
    class InsufficientBalance(message: String = "DeepSeek 账户余额不足，请充值后重试") : TranslationException(message)

    /** HTTP 429：触发接口限流 */
    class RateLimited(message: String = "触发 API 限流，已自动暂停采样") : TranslationException(message)

    /** 网络超时、非预期状态码或响应解析异常 */
    class ApiError(message: String, cause: Throwable? = null) : TranslationException(message, cause)
}

/**
 * 翻译引擎统一抽象接口。
 *
 * 默认实现为 [DeepSeekTranslator]（兼容所有 OpenAI 协议接口与本地 Ollama）；
 * 社区开发者可实现此接口接入其他本地 NMT 或大模型服务。
 */
interface TranslatorEngine {

    /**
     * 批量原位翻译：单次请求翻译当前帧所有未命中缓存的文本块，返回 blockId -> translatedText 映射。
     */
    suspend fun translateBatch(
        blocks: List<OcrBlock>,
        config: AppConfig
    ): Map<Int, String>

    /**
     * 单区域 SSE 流式翻译（用于独立字幕框模式，零等待首字上屏）。
     *
     * @param text 合并后的单区域原文
     * @param config 当前应用配置
     * @param onDelta 每收到一个流式增量片段时的回调（传入完整累计译文）
     * @return 最终完整译文
     */
    suspend fun translateStream(
        text: String,
        config: AppConfig,
        onDelta: (accumulatedText: String) -> Unit
    ): String

    /** 立即取消正在进行中的网络请求（防止旧帧译文覆盖新画面）。 */
    fun cancelCurrent()

    /** 清空对话滑动窗口上下文。 */
    fun clearContext()
}
