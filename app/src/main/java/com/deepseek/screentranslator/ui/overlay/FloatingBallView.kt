package com.deepseek.screentranslator.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 可拖动吸附边缘的控制悬浮球。
 *
 * 交互规范：
 * - 单击：触发单次全屏 / ROI 翻译
 * - 长按：开启或暂停实时自动翻译
 * - 双击：进入 ROI 区域框选（或快捷操作）
 * - 拖动释放：自动吸附到屏幕左/右边缘
 */
@SuppressLint("ViewConstructor")
class FloatingBallView(
    context: Context,
    private val windowManager: WindowManager,
    private val onSingleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onDoubleTap: () -> Unit
) : View(context) {

    private val sizePx = dpToPx(52f).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    private val mainHandler = Handler(Looper.getMainLooper())

    private var isAutoMode = false
    private var isBusy = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(2.5f)
        color = 0xFFFFFFFF.toInt()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        textSize = dpToPx(13f)
        isFakeBoldText = true
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var initialX = 0
    private var initialY = 0
    private var isDragging = false
    private var longPressFired = false
    private var lastTapTimeMs = 0L

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            longPressFired = true
            onLongPress()
        }
    }

    private val singleTapRunnable = Runnable {
        onSingleTap()
    }

    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        sizePx,
        sizePx,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dpToPx(12f).toInt()
        y = dpToPx(240f).toInt()
    }

    fun updateVisualState(autoTranslating: Boolean, busy: Boolean) {
        isAutoMode = autoTranslating
        isBusy = busy
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - dpToPx(3f)

        bgPaint.color = when {
            isBusy -> 0xE6F59E0B.toInt()       // 琥珀色：翻译中
            isAutoMode -> 0xE610B981.toInt()   // 翠绿色：实时自动翻译中
            else -> 0xE62563EB.toInt()         // 科技蓝：待机/单次翻译
        }
        canvas.drawCircle(cx, cy, radius, bgPaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        val label = when {
            isBusy -> "..."
            isAutoMode -> "实时"
            else -> "译"
        }
        val fontMetrics = textPaint.fontMetrics
        val baseline = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(label, cx, baseline, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                initialX = layoutParams.x
                initialY = layoutParams.y
                isDragging = false
                longPressFired = false
                mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!isDragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    isDragging = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.removeCallbacks(singleTapRunnable)
                }
                if (isDragging) {
                    layoutParams.x = (initialX + dx.toInt()).coerceAtLeast(0)
                    layoutParams.y = (initialY + dy.toInt()).coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(this, layoutParams) }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                if (isDragging) {
                    snapToHorizontalEdge()
                } else if (!longPressFired) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapTimeMs <= doubleTapTimeout) {
                        mainHandler.removeCallbacks(singleTapRunnable)
                        lastTapTimeMs = 0L
                        onDoubleTap()
                    } else {
                        lastTapTimeMs = now
                        mainHandler.postDelayed(singleTapRunnable, doubleTapTimeout)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                mainHandler.removeCallbacks(singleTapRunnable)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun snapToHorizontalEdge() {
        val screenWidth = resources.displayMetrics.widthPixels
        val margin = dpToPx(8f).toInt()
        val center = layoutParams.x + sizePx / 2
        val targetX = if (abs(center) < screenWidth / 2) margin else (screenWidth - sizePx - margin).coerceAtLeast(0)
        layoutParams.x = targetX
        runCatching { windowManager.updateViewLayout(this, layoutParams) }
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    }
}
