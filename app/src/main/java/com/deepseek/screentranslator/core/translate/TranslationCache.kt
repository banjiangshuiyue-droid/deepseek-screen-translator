package com.deepseek.screentranslator.core.translate

import com.deepseek.screentranslator.core.model.TargetLanguage
import kotlin.math.max
import kotlin.math.min

/**
 * 第三道省流拦截网：文本相似度去重（标准化 Levenshtein 编辑距离）+ 本地 LruCache 词条缓存。
 *
 * 采用纯 Kotlin 线程安全 LRU Map 实现，既可在 Android 运行时零开销工作，也可直接在纯 JVM 单元测试中验证。
 */
class TranslationCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val lock = Any()

    private val lruMap = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > maxEntries
        }
    }

    private var lastFrameNormalizedText: String = ""

    /**
     * 查询词条缓存。命中直接返回译文（0ms，0 Token 消耗），未命中返回 null。
     */
    fun get(targetLang: TargetLanguage, sourceText: String): String? {
        val key = buildKey(targetLang, sourceText)
        return synchronized(lock) { lruMap[key] }
    }

    /**
     * 写入词条缓存。
     */
    fun put(targetLang: TargetLanguage, sourceText: String, translatedText: String) {
        if (sourceText.isBlank() || translatedText.isBlank()) return
        val key = buildKey(targetLang, sourceText)
        synchronized(lock) {
            lruMap[key] = translatedText
        }
    }

    /**
     * 判断当前帧全部 OCR 文本拼接结果与上一帧已翻译文本是否高度相似（默认阈值 > 0.90）。
     * 若相似度超过阈值，直接丢弃本次触发并保持当前悬浮译文，防止画面微闪导致重复扣费。
     */
    fun isDuplicateOfLastFrame(
        combinedText: String,
        similarityThreshold: Double = DEFAULT_SIMILARITY_THRESHOLD
    ): Boolean {
        val normalized = normalizeText(combinedText)
        if (normalized.isEmpty()) return true
        val previous = synchronized(lock) { lastFrameNormalizedText }
        if (previous.isEmpty()) return false
        return normalizedSimilarity(previous, normalized) > similarityThreshold
    }

    /** 记录当前帧已成功翻译的拼接原文。 */
    fun markFrameTranslated(combinedText: String) {
        val normalized = normalizeText(combinedText)
        synchronized(lock) {
            lastFrameNormalizedText = normalized
        }
    }

    /** 重置上一帧比对基线（例如用户手动单击翻译、切换 ROI 或清空屏幕时）。 */
    fun resetLastFrame() {
        synchronized(lock) {
            lastFrameNormalizedText = ""
        }
    }

    /** 清空全部词条缓存与上一帧基线。 */
    fun clearAll() {
        synchronized(lock) {
            lruMap.clear()
            lastFrameNormalizedText = ""
        }
    }

    fun size(): Int = synchronized(lock) { lruMap.size }

    private fun buildKey(targetLang: TargetLanguage, sourceText: String): String {
        return "${targetLang.name}|${normalizeText(sourceText)}"
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 800
        const val DEFAULT_SIMILARITY_THRESHOLD = 0.90

        private val MULTI_SPACE_REGEX = Regex("\\s+")

        /** 空白符归一化 */
        fun normalizeText(text: String): String {
            return text.trim().replace(MULTI_SPACE_REGEX, " ")
        }

        /**
         * 计算两段文本的 Levenshtein 编辑距离（空间复杂度 O(min(m, n))）。
         */
        fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length

            val (shortStr, longStr) = if (a.length <= b.length) a to b else b to a
            var prev = IntArray(shortStr.length + 1) { it }
            var curr = IntArray(shortStr.length + 1)

            for (i in 1..longStr.length) {
                curr[0] = i
                val longChar = longStr[i - 1]
                for (j in 1..shortStr.length) {
                    val cost = if (longChar == shortStr[j - 1]) 0 else 1
                    curr[j] = min(
                        min(curr[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[shortStr.length]
        }

        /**
         * 标准化编辑距离相似度：1.0 - distance / max(lenA, lenB)，值域 [0.0, 1.0]。
         */
        fun normalizedSimilarity(a: String, b: String): Double {
            val normA = normalizeText(a)
            val normB = normalizeText(b)
            if (normA.isEmpty() && normB.isEmpty()) return 1.0
            val maxLen = max(normA.length, normB.length)
            if (maxLen == 0) return 1.0
            val dist = levenshteinDistance(normA, normB)
            return (1.0 - dist.toDouble() / maxLen).coerceIn(0.0, 1.0)
        }
    }
}
