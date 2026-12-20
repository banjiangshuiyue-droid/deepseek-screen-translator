package com.deepseek.screentranslator.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 独立悬浮字幕框（可选增强：适配单区域 SSE 流式输出，零等待打字机首字上屏）。
 * 支持自由拖动位置。
 */
@SuppressLint("ViewConstructor")
class SubtitleBoxView(
    context: Context,
    private val windowManager: WindowManager
) : LinearLayout(context) {

    private val subtitleTextView: TextView
    private var downRawX = 0f
    private var downRawY = 0f
    private var initialX = 0
    private var initialY = 0

    val layoutParams: WindowManager.LayoutParams = WindowManager.LayoutParams(
        (resources.displayMetrics.widthPixels * 0.88f).toInt(),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = (resources.displayMetrics.widthPixels * 0.06f).toInt()
        y = (resources.displayMetrics.heightPixels * 0.72f).toInt()
    }

    init {
        orientation = VERTICAL
        val padH = dpToPx(14f).toInt()
        val padV = dpToPx(10f).toInt()
        setPadding(padH, padV, padH, padV)

        background = GradientDrawable().apply {
            setColor(0xD90F172A.toInt())
            cornerRadius = dpToPx(12f)
            setStroke(dpToPx(1f).toInt(), 0x6638BDF8)
        }

        subtitleTextView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setLineSpacing(dpToPx(3f), 1.0f)
            text = "等待字幕识别..."
        }
        addView(subtitleTextView)
    }

    fun updateText(text: String) {
        subtitleTextView.text = text.ifBlank { "等待字幕识别..." }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                initialX = layoutParams.x
                initialY = layoutParams.y
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                layoutParams.x = (initialX + (event.rawX - downRawX).toInt()).coerceAtLeast(0)
                layoutParams.y = (initialY + (event.rawY - downRawY).toInt()).coerceAtLeast(0)
                runCatching { windowManager.updateViewLayout(this, layoutParams) }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    }
}
