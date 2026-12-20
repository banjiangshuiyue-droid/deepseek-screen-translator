package com.deepseek.screentranslator.core.ocr

import com.deepseek.screentranslator.core.model.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBlockMergerTest {

    @Test
    fun `isNoise filters empty strings pure numbers punctuation and single symbols`() {
        assertTrue(TextBlockMerger.isNoise(""))
        assertTrue(TextBlockMerger.isNoise("   "))
        assertTrue(TextBlockMerger.isNoise("12345"))
        assertTrue(TextBlockMerger.isNoise("99.5%"))
        assertTrue(TextBlockMerger.isNoise("...?!"))
        assertTrue(TextBlockMerger.isNoise("+"))
        assertFalse(TextBlockMerger.isNoise("Start Game"))
        assertFalse(TextBlockMerger.isNoise("开始"))
        assertFalse(TextBlockMerger.isNoise("HP 120"))
    }

    @Test
    fun `mergeAndFilter clusters vertically close overlapping lines and restores ROI offset`() {
        val rawLines = listOf(
            RawTextLine("Welcome to the", IntRect(left = 10, top = 20, right = 200, bottom = 50)),
            RawTextLine("ancient dungeon.", IntRect(left = 12, top = 60, right = 210, bottom = 90)),
            RawTextLine("12345", IntRect(left = 300, top = 20, right = 360, bottom = 50)),
            RawTextLine("Settings", IntRect(left = 10, top = 200, right = 130, bottom = 230))
        )

        val blocks = TextBlockMerger.mergeAndFilter(
            rawLines = rawLines,
            roiOffsetX = 100,
            roiOffsetY = 500,
            joinWithSpace = true
        )

        assertEquals(2, blocks.size)

        // 第一段合并了两行并加上了 ROI 偏移量
        assertEquals("Welcome to the ancient dungeon.", blocks[0].text)
        assertEquals(IntRect(110, 520, 310, 590), blocks[0].boundingBox)

        // 第二段独立保留
        assertEquals("Settings", blocks[1].text)
        assertEquals(IntRect(110, 700, 230, 730), blocks[1].boundingBox)
    }
}
