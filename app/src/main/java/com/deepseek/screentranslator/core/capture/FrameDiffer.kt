package com.deepseek.screentranslator.core.capture

import android.graphics.Bitmap
import kotlin.math.abs

/**
 * 64×64 灰度帧差（MAD）+ 稳定性防抖状态机。
 *
 * 状态流转：
 * 1. [State.IDLE] --(MAD > diffThreshold)--> [State.CHANGING]，记录 lastChangeTime = now
 * 2. [State.CHANGING]:
 *    - 若下一帧仍 MAD > diffThreshold：刷新 lastChangeTime = now（说明打字机仍在逐字输出或画面滚动）
 *    - 若连续画面 MAD <= diffThreshold 且 (now - lastChangeTime >= stableDelayMs)：
 *      触发一次“有效画面事件” [Decision.TRIGGER_OCR]，随后切回 [State.IDLE]
 */
class FrameDiffer(
    var diffThreshold: Double = DEFAULT_DIFF_THRESHOLD,
    var stableDelayMs: Long = DEFAULT_STABLE_DELAY_MS
) {

    enum class State { IDLE, CHANGING }

    enum class Decision {
        /** 画面静止或仍在动画变化中，丢弃该帧 */
        IGNORE,
        /** 画面变化后已稳定达到 stableDelayMs，触发 OCR 与翻译 */
        TRIGGER_OCR
    }

    var state: State = State.IDLE
        private set

    private var previousGray: IntArray? = null
    private var lastChangeTimeMs: Long = 0L

    /**
     * 对 Android Bitmap 执行 64×64 灰度缩放并送入状态机评估。
     * 注意：该方法不会回收传入的 [bitmap]，由调用方统一管理生命周期。
     */
    fun evaluateBitmap(bitmap: Bitmap, nowMs: Long = System.currentTimeMillis()): Decision {
        val gray = downsampleToGray64(bitmap)
        return evaluateGrayFrame(gray, nowMs)
    }

    /**
     * 纯 Kotlin 灰度数组入口（长度需为 64×64 = 4096，值域 0..255），便于纯 JVM 单元测试。
     */
    fun evaluateGrayFrame(currentGray: IntArray, nowMs: Long): Decision {
        require(currentGray.size == SAMPLE_PIXELS) {
            "Expected $SAMPLE_PIXELS grayscale pixels, got ${currentGray.size}"
        }

        val prev = previousGray
        if (prev == null) {
            // 首帧仅记录基线，直接切入 CHANGING 并在稳定后触发或由外部手动触发
            previousGray = currentGray.copyOf()
            state = State.CHANGING
            lastChangeTimeMs = nowMs
            return Decision.IGNORE
        }

        val mad = computeMad(prev, currentGray)
        previousGray = currentGray.copyOf()

        return when (state) {
            State.IDLE -> {
                if (mad > diffThreshold) {
                    state = State.CHANGING
                    lastChangeTimeMs = nowMs
                }
                Decision.IGNORE
            }

            State.CHANGING -> {
                if (mad > diffThreshold) {
                    // 画面仍在变化（例如打字机字幕、滚动动画），刷新计时器
                    lastChangeTimeMs = nowMs
                    Decision.IGNORE
                } else if (nowMs - lastChangeTimeMs >= stableDelayMs) {
                    // 画面已趋于稳定，触发一次有效识别事件
                    state = State.IDLE
                    Decision.TRIGGER_OCR
                } else {
                    Decision.IGNORE
                }
            }
        }
    }

    /** 重置状态机（例如切换 ROI、横竖屏旋转或重启服务时调用）。 */
    fun reset() {
        state = State.IDLE
        previousGray = null
        lastChangeTimeMs = 0L
    }

    companion object {
        const val SAMPLE_SIZE = 64
        const val SAMPLE_PIXELS = SAMPLE_SIZE * SAMPLE_SIZE
        const val DEFAULT_DIFF_THRESHOLD = 8.0
        const val DEFAULT_STABLE_DELAY_MS = 220L

        /**
         * 计算两帧 64×64 灰度图的平均绝对像素差（Mean Absolute Difference, MAD）。
         */
        fun computeMad(frameA: IntArray, frameB: IntArray): Double {
            require(frameA.size == frameB.size && frameA.isNotEmpty())
            var sum = 0L
            for (i in frameA.indices) {
                sum += abs(frameA[i] - frameB[i])
            }
            return sum.toDouble() / frameA.size
        }

        /**
         * 将任意尺寸 Bitmap 缩放到 64×64 并提取单通道灰度数组（0..255）。
         */
        fun downsampleToGray64(bitmap: Bitmap): IntArray {
            val scaled = Bitmap.createScaledBitmap(bitmap, SAMPLE_SIZE, SAMPLE_SIZE, false)
            val pixels = IntArray(SAMPLE_PIXELS)
            try {
                scaled.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            } finally {
                if (scaled !== bitmap && !scaled.isRecycled) {
                    scaled.recycle()
                }
            }
            val gray = IntArray(SAMPLE_PIXELS)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                // 标准 Rec.601 灰度近似
                gray[i] = ((299 * r + 587 * g + 114 * b) / 1000).coerceIn(0, 255)
            }
            return gray
        }
    }
}
