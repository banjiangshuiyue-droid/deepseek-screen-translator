package com.deepseek.screentranslator.core.translate

import com.deepseek.screentranslator.core.model.TargetLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationCacheTest {

    @Test
    fun `levenshteinDistance and normalizedSimilarity compute accurately`() {
        assertEquals(0, TranslationCache.levenshteinDistance("Start Game", "Start Game"))
        assertEquals(1, TranslationCache.levenshteinDistance("Start Game", "Start Games"))
        val sim = TranslationCache.normalizedSimilarity(
            "Press any key to continue.",
            "Press any key to continue!"
        )
        assertTrue("Expected similarity > 0.90, got $sim", sim > 0.90)
    }

    @Test
    fun `isDuplicateOfLastFrame blocks minor OCR flicker above 90 percent similarity`() {
        val cache = TranslationCache(maxEntries = 10)
        cache.markFrameTranslated("The hero enters the dark forest.")

        // 仅 1 个字符轻微闪烁（相似度 ~96.8% > 90%），应拦截
        assertTrue(cache.isDuplicateOfLastFrame("The hero enters the dark forest!"))

        // 替换为新对话，应放行
        assertFalse(cache.isDuplicateOfLastFrame("A wild slime appears ahead!"))
    }

    @Test
    fun `lruCache evicts least recently used entries beyond capacity`() {
        val cache = TranslationCache(maxEntries = 2)
        cache.put(TargetLanguage.SIMPLIFIED_CHINESE, "Start", "开始")
        cache.put(TargetLanguage.SIMPLIFIED_CHINESE, "Options", "设置")

        // 访问 Start 刷新其活跃度
        assertEquals("开始", cache.get(TargetLanguage.SIMPLIFIED_CHINESE, "Start"))

        // 插入第 3 条，应淘汰最久未使用的 Options
        cache.put(TargetLanguage.SIMPLIFIED_CHINESE, "Exit", "退出")
        assertEquals("开始", cache.get(TargetLanguage.SIMPLIFIED_CHINESE, "Start"))
        assertEquals("退出", cache.get(TargetLanguage.SIMPLIFIED_CHINESE, "Exit"))
        assertNull(cache.get(TargetLanguage.SIMPLIFIED_CHINESE, "Options"))
    }
}
