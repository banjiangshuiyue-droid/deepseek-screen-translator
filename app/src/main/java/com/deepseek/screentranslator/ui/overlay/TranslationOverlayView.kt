package com.deepseek.screentranslator.ui.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.deepseek.screentranslator.core.model.TranslatedBlock

/**
 * 全屏穿透式原位译文渲染层（纯原生 View + Canvas）。
 *
 * 关键特性：
 * - 设置 FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN，
 *   所有点击与滑动事件 100% 穿透到底层游戏或 App；
 * - 6dp 圆角背景块覆盖原文；
 * - StaticLayout.Builder 二分法在 [10sp, 22sp] 内自适应计算最大可用字号；
 * - 极端长译文时矩形底部微幅向下扩展，保证文字不被截断。
 */
class TranslationOverlayView(context: Context) : View(context) {

    private var blocks: List<TranslatedBlock> = emptyList()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
    }

    private val cornerRadiusPx = dpToPx(6f)
    private val paddingHPx = dpToPx(5f)
    private val paddingVPx = dpToPx(3f)
    private val minTextSizePx = spToPx(10f)
    private val maxTextSizePx = spToPx(22f)
    private val drawRect = RectF()

    fun updateBlocks(newBlocks: List<TranslatedBlock>) {
        blocks = newBlocks
        invalidate()
    }

    fun clear() {
        if (blocks.isNotEmpty()) {
            blocks = emptyList()
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (blocks.isEmpty()) return

        val screenH = height.toFloat().coerceAtLeast(1f)
        val screenW = width.toFloat().coerceAtLeast(1f)

        for (block in blocks) {
            if (block.translatedText.isBlank()) continue

            val box = block.boundingBox
            val availWidth = (box.width - (paddingHPx * 2).toInt()).coerceAtLeast(dpToPx(24f).toInt())
            val availHeight = (box.height - (paddingVPx * 2).toInt()).coerceAtLeast(dpToPx(14f).toInt())

            textPaint.color = block.textColor
            val fittedLayout = buildFittedStaticLayout(
                text = block.translatedText,
                availWidth = availWidth,
                availHeight = availHeight
            )

            val neededBottom = box.top + fittedLayout.height + paddingVPx * 2f
            val finalBottom = maxOf(box.bottom.toFloat(), neededBottom).coerceAtMost(screenH - dpToPx(4f))
            val finalRight = maxOf(box.right.toFloat(), box.left + availWidth + paddingHPx * 2f)
                .coerceAtMost(screenW - dpToPx(2f))

            drawRect.set(
                box.left.toFloat().coerceAtLeast(0f),
                box.top.toFloat().coerceAtLeast(0f),
                finalRight,
                finalBottom
            )

            bgPaint.color = block.backgroundColor
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, bgPaint)

            val textTop = drawRect.top + ((drawRect.height() - fittedLayout.height) / 2f).coerceAtLeast(paddingVPx)
            canvas.save()
            canvas.translate(drawRect.left + paddingHPx, textTop)
            fittedLayout.draw(canvas)
            canvas.restore()
        }
    }

    /**
     * 在 [10sp, 22sp] 区间内使用二分查找确定可容纳于 [availHeight] 内的最大字号。
     */
    private fun buildFittedStaticLayout(
        text: String,
        availWidth: Int,
        availHeight: Int
    ): StaticLayout {
        var low = minTextSizePx
        var high = maxTextSizePx
        var bestSize = minTextSizePx

        // 7 次二分迭代精度已小于 0.1sp，耗时极低
        repeat(7) {
            val mid = (low + high) / 2f
            textPaint.textSize = mid
            val layout = createStaticLayout(text, availWidth)
            if (layout.height <= availHeight) {
                bestSize = mid
                low = mid
            } else {
                high = mid
            }
        }

        textPaint.textSize = bestSize
        return createStaticLayout(text, availWidth)
    }

    private fun createStaticLayout(text: String, widthPx: Int): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, widthPx.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .build()
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    }

    private fun spToPx(sp: Float): Float {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
    }

    companion object {
        fun createLayoutParams(): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
    }
}
