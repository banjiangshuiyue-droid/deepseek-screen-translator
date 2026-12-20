package com.deepseek.screentranslator.core.model

import android.graphics.Rect
import kotlinx.serialization.Serializable

/**
 * 源语言枚举（用于自动选择对应的 ML Kit 离线 OCR 识别器）。
 */
@Serializable
enum class SourceLanguage(val displayName: String, val code: String) {
    ENGLISH("英语 / 拉丁语系", "en"),
    JAPANESE("日语", "ja"),
    KOREAN("韩语", "ko"),
    CHINESE("中文", "zh")
}

/**
 * 目标语言枚举（注入固定 System Prompt）。
 */
@Serializable
enum class TargetLanguage(val displayName: String, val promptName: String) {
    SIMPLIFIED_CHINESE("简体中文", "简体中文"),
    TRADITIONAL_CHINESE("繁体中文", "繁體中文"),
    ENGLISH("English", "English"),
    JAPANESE("日本語", "日本語"),
    KOREAN("한국어", "한국어")
}

/**
 * 翻译展示模式。
 */
@Serializable
enum class TranslationMode(val displayName: String) {
    /** 全屏穿透式原位覆盖（批量 JSON 模式） */
    IN_PLACE_OVERLAY("原位覆盖模式（批量 JSON）"),
    /** 独立悬浮字幕框（单区域 SSE 流式模式） */
    SUBTITLE_BOX("独立字幕框（SSE 流式）")
}

/**
 * 屏幕 ROI（感兴趣区域）矩形，使用全屏绝对像素坐标。
 */
@Serializable
data class RoiRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isValid: Boolean get() = width >= 32 && height >= 32

    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)
}

/**
 * 用户自定义术语表条目。
 */
@Serializable
data class GlossaryEntry(
    val source: String,
    val target: String
)

/**
 * 纯 Kotlin 整数矩形（便于核心算法在纯 JVM 单元测试中不依赖 Android Rect）。
 */
data class IntRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerY: Float get() = (top + bottom) / 2f

    fun union(other: IntRect): IntRect = IntRect(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom)
    )

    fun offset(dx: Int, dy: Int): IntRect = IntRect(
        left = left + dx,
        top = top + dy,
        right = right + dx,
        bottom = bottom + dy
    )

    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)

    companion object {
        fun fromAndroidRect(rect: Rect): IntRect = IntRect(rect.left, rect.top, rect.right, rect.bottom)
    }
}

/**
 * 本地 OCR 识别并聚类后的自然段落块。
 *
 * @property id 当前帧内唯一编号，与批量 JSON 协议中的 id 一一对应
 * @property text 识别并合并后的自然段落文本
 * @property boundingBox 相对于全屏的精确像素坐标（已还原 ROI 偏移量）
 * @property estimatedBgColor 预先从原图边缘中位数采样的背景色（ARGB）
 */
data class OcrBlock(
    val id: Int,
    val text: String,
    val boundingBox: IntRect,
    val estimatedBgColor: Int = 0
)

/**
 * 完成翻译后的屏幕渲染块。
 */
data class TranslatedBlock(
    val id: Int,
    val originalText: String,
    val translatedText: String,
    val boundingBox: IntRect,
    val backgroundColor: Int,
    val textColor: Int
)

/**
 * 对话上下文消息（用于 3~5 轮滑动窗口保持术语与人名一致）。
 */
@Serializable
data class ChatMessage(
    val role: String,
    val content: String
)

/**
 * 应用全局配置（BYOK，默认指向 DeepSeek deepseek-flash）。
 */
data class AppConfig(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_BASE_URL,
    val modelName: String = DEFAULT_MODEL_NAME,
    val sourceLanguage: SourceLanguage = SourceLanguage.ENGLISH,
    val targetLanguage: TargetLanguage = TargetLanguage.SIMPLIFIED_CHINESE,
    val translationMode: TranslationMode = TranslationMode.IN_PLACE_OVERLAY,
    val sampleIntervalMs: Long = 350L,
    val diffThreshold: Double = 8.0,
    val stableDelayMs: Long = 220L,
    val contextWindowTurns: Int = 3,
    val roiRect: RoiRect? = null,
    val glossary: List<GlossaryEntry> = emptyList()
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_MODEL_NAME = "deepseek-flash"
    }
}

/**
 * 实时翻译服务运行状态（供 HomeScreen 实时观测）。
 */
data class ServiceRuntimeState(
    val isRunning: Boolean = false,
    val isAutoTranslating: Boolean = false,
    val lastLatencyMs: Long? = null,
    val cacheHitCount: Int = 0,
    val apiRequestCount: Int = 0,
    val statusMessage: String = "未启动",
    val errorBanner: String? = null
)
