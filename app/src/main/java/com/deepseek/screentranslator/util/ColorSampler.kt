package com.deepseek.screentranslator.util

import android.graphics.Bitmap
import com.deepseek.screentranslator.core.model.IntRect

/**
 * 截屏边缘主色调中位数采样与感知亮度对比度计算工具。
 *
 * 在原图 Bitmap 回收前，针对文本框四条边框向外偏移 2px 采样像素，
 * 分别取 R/G/B 通道中位数（抗文字笔画干扰能力远优于平均值），
 * 并按感知亮度 Y = 0.299R + 0.587G + 0.114B 自动决策黑/白字体颜色。
 */
object ColorSampler {

    const val DARK_TEXT_COLOR: Int = 0xFF1A202C.toInt()
    const val LIGHT_TEXT_COLOR: Int = 0xFFFFFFFF.toInt()
    private const val DEFAULT_FALLBACK_BG: Int = 0xE61A202C.toInt()

    /**
     * 从 Bitmap 中对目标局部矩形的四条外边缘进行中位数吸色。
     *
     * @param bitmap 待采样的截屏（或 ROI 裁剪图）
     * @param localBox 相对于该 bitmap 左上角的矩形区域
     * @param borderOffsetPx 向外偏移像素数，默认 2px
     * @param samplesPerEdge 每条边采样点数，默认 8 个
     */
    fun sampleEdgeMedianColor(
        bitmap: Bitmap,
        localBox: IntRect,
        borderOffsetPx: Int = 2,
        samplesPerEdge: Int = 8
    ): Int {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return DEFAULT_FALLBACK_BG
        }

        val maxX = bitmap.width - 1
        val maxY = bitmap.height - 1
        val left = localBox.left.coerceIn(0, maxX)
        val right = localBox.right.coerceIn(0, maxX)
        val top = localBox.top.coerceIn(0, maxY)
        val bottom = localBox.bottom.coerceIn(0, maxY)

        val topY = (top - borderOffsetPx).coerceIn(0, maxY)
        val bottomY = (bottom + borderOffsetPx).coerceIn(0, maxY)
        val leftX = (left - borderOffsetPx).coerceIn(0, maxX)
        val rightX = (right + borderOffsetPx).coerceIn(0, maxX)

        val pixels = ArrayList<Int>(samplesPerEdge * 4)
        val stepCount = samplesPerEdge.coerceAtLeast(2)

        for (i in 0 until stepCount) {
            val ratio = i.toFloat() / (stepCount - 1)
            val x = (left + (right - left) * ratio).toInt().coerceIn(0, maxX)
            val y = (top + (bottom - top) * ratio).toInt().coerceIn(0, maxY)

            pixels.add(bitmap.getPixel(x, topY))
            pixels.add(bitmap.getPixel(x, bottomY))
            pixels.add(bitmap.getPixel(leftX, y))
            pixels.add(bitmap.getPixel(rightX, y))
        }

        return computeMedianRgb(pixels)
    }

    /**
     * 对一组 ARGB 像素分别计算 R/G/B 通道中位数，返回带 92% 不透明度的融合底色。
     */
    fun computeMedianRgb(argbPixels: List<Int>, alpha: Int = 235): Int {
        if (argbPixels.isEmpty()) return DEFAULT_FALLBACK_BG
        val reds = IntArray(argbPixels.size)
        val greens = IntArray(argbPixels.size)
        val blues = IntArray(argbPixels.size)

        for (i in argbPixels.indices) {
            val c = argbPixels[i]
            reds[i] = (c shr 16) and 0xFF
            greens[i] = (c shr 8) and 0xFF
            blues[i] = c and 0xFF
        }

        reds.sort()
        greens.sort()
        blues.sort()

        val mid = argbPixels.size / 2
        val r = reds[mid]
        val g = greens[mid]
        val b = blues[mid]
        val a = alpha.coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * 计算感知亮度 Y = 0.299R + 0.587G + 0.114B。
     */
    fun computePerceptualLuminance(argbColor: Int): Double {
        val r = (argbColor shr 16) and 0xFF
        val g = (argbColor shr 8) and 0xFF
        val b = argbColor and 0xFF
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    /**
     * 亮度自适应字体颜色：Y > 128 返回深灰黑（#1A202C），否则返回纯白（#FFFFFF）。
     */
    fun chooseAdaptiveTextColor(bgColor: Int): Int {
        return if (computePerceptualLuminance(bgColor) > 128.0) {
            DARK_TEXT_COLOR
        } else {
            LIGHT_TEXT_COLOR
        }
    }
}
