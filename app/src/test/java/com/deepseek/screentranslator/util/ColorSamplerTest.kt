package com.deepseek.screentranslator.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorSamplerTest {

    @Test
    fun `computeMedianRgb resists bright stroke outliers`() {
        // 4 个深蓝背景点 + 1 个纯白噪点，中位数应保持深蓝不受白点拉偏
        val darkBlue = 0xFF102030.toInt()
        val pureWhite = 0xFFFFFFFF.toInt()
        val median = ColorSampler.computeMedianRgb(
            listOf(darkBlue, darkBlue, pureWhite, darkBlue, darkBlue),
            alpha = 255
        )
        assertEquals(darkBlue, median)
    }

    @Test
    fun `chooseAdaptiveTextColor picks dark text on bright background and white text on dark background`() {
        val brightYellow = 0xFFFFF59D.toInt()
        val darkSlate = 0xFF1E293B.toInt()

        assertEquals(ColorSampler.DARK_TEXT_COLOR, ColorSampler.chooseAdaptiveTextColor(brightYellow))
        assertEquals(ColorSampler.LIGHT_TEXT_COLOR, ColorSampler.chooseAdaptiveTextColor(darkSlate))
    }
}
