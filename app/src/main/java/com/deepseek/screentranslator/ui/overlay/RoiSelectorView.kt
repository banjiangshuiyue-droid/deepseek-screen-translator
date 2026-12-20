package com.deepseek.screentranslator.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.deepseek.screentranslator.core.model.RoiRect
import kotlin.math.max
import kotlin.math.min

/**
 * 半透明拖拽框选 ROI（感兴趣区域）交互层。
 *
 * 用户可直接在屏幕上拖动绘制矩形框（例如游戏底部对话条），点击“确认选区”后保存 RoiRect 并自动移除视图，
 * 点击“重置全屏”则恢复全屏翻译模式。
 */
@SuppressLint("ViewConstructor")
class RoiSelectorView(
    context: Context,
    initialRoi: RoiRect?,
    private val onConfirm: (RoiRect?) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val canvasOverlay = SelectionCanvasView(context, initialRoi)

    init {
        addView(
            canvasOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val buttonBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC0F172A.toInt())
            val pad = dpToPx(10f).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val btnConfirm = Button(context).apply {
            text = "确认选区"
            setOnClickListener {
                onConfirm(canvasOverlay.currentRoi())
            }
        }
        val btnFullScreen = Button(context).apply {
            text = "重置全屏"
            setOnClickListener {
                onConfirm(null)
            }
        }
        val btnCancel = Button(context).apply {
            text = "取消"
            setOnClickListener {
                onCancel()
            }
        }

        buttonBar.addView(btnConfirm)
        buttonBar.addView(btnFullScreen)
        buttonBar.addView(btnCancel)

        val barParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dpToPx(48f).toInt()
        }
        addView(buttonBar, barParams)
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    }

    @SuppressLint("ViewConstructor")
    private class SelectionCanvasView(
        context: Context,
        initialRoi: RoiRect?
    ) : View(context) {

        private val scrimPaint = Paint().apply {
            color = 0x88000000.toInt()
            style = Paint.Style.FILL
        }
        private val clearPaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF38BDF8.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            textAlign = Paint.Align.CENTER
        }

        private val selectionRect = RectF()
        private var startX = 0f
        private var startY = 0f
        private var hasSelection = false

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            if (initialRoi != null && initialRoi.isValid) {
                selectionRect.set(
                    initialRoi.left.toFloat(),
                    initialRoi.top.toFloat(),
                    initialRoi.right.toFloat(),
                    initialRoi.bottom.toFloat()
                )
                hasSelection = true
            }
        }

        fun currentRoi(): RoiRect? {
            if (!hasSelection) return null
            val roi = RoiRect(
                left = selectionRect.left.toInt(),
                top = selectionRect.top.toInt(),
                right = selectionRect.right.toInt(),
                bottom = selectionRect.bottom.toInt()
            )
            return if (roi.isValid) roi else null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            if (hasSelection && selectionRect.width() > 8f && selectionRect.height() > 8f) {
                canvas.drawRect(selectionRect, clearPaint)
                canvas.drawRect(selectionRect, borderPaint)
            } else {
                canvas.drawText(
                    "手指拖动框选需要实时翻译的区域",
                    width / 2f,
                    height * 0.35f,
                    hintPaint
                )
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    selectionRect.set(startX, startY, startX, startY)
                    hasSelection = true
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    selectionRect.set(
                        min(startX, event.x).coerceAtLeast(0f),
                        min(startY, event.y).coerceAtLeast(0f),
                        max(startX, event.x).coerceAtMost(width.toFloat()),
                        max(startY, event.y).coerceAtMost(height.toFloat())
                    )
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        fun createLayoutParams(): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
    }
}
