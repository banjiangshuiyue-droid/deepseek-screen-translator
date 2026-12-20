package com.deepseek.screentranslator.core.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameDifferTest {

    private fun solidFrame(grayValue: Int): IntArray = IntArray(FrameDiffer.SAMPLE_PIXELS) { grayValue }

    @Test
    fun `computeMad returns exact average absolute difference`() {
        val a = solidFrame(20)
        val b = solidFrame(35)
        assertEquals(15.0, FrameDiffer.computeMad(a, b), 0.0001)
    }

    @Test
    fun `static screen triggers once after initial stabilization then stays idle`() {
        val differ = FrameDiffer(diffThreshold = 8.0, stableDelayMs = 200L)
        val frame = solidFrame(100)

        // 首帧建立基线，切入 CHANGING
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(frame, nowMs = 0L))
        // 100ms 尚未满足 200ms 稳定时长
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(frame, nowMs = 100L))
        // 220ms 稳定达标，触发一次 OCR 并切回 IDLE
        assertEquals(FrameDiffer.Decision.TRIGGER_OCR, differ.evaluateGrayFrame(frame, nowMs = 220L))
        assertEquals(FrameDiffer.State.IDLE, differ.state)

        // 后续画面持续静止（即使 5 分钟）均不再触发
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(frame, nowMs = 5_000L))
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(frame, nowMs = 300_000L))
    }

    @Test
    fun `typewriter animation suppresses triggers until text stops changing`() {
        val differ = FrameDiffer(diffThreshold = 8.0, stableDelayMs = 220L)

        // 建立初始基线并完成首帧触发进入 IDLE
        differ.evaluateGrayFrame(solidFrame(10), 0L)
        assertEquals(FrameDiffer.Decision.TRIGGER_OCR, differ.evaluateGrayFrame(solidFrame(10), 250L))

        // 打字机逐字输出：每 150ms 画面灰度发生显著变化（MAD = 20 > 8）
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(solidFrame(30), 400L))
        assertEquals(FrameDiffer.State.CHANGING, differ.state)
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(solidFrame(50), 550L))
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(solidFrame(70), 700L))

        // 文字停稳 100ms（仍不足 220ms）
        assertEquals(FrameDiffer.Decision.IGNORE, differ.evaluateGrayFrame(solidFrame(70), 800L))

        // 文字停稳满 230ms，精准触发一次 OCR
        assertEquals(FrameDiffer.Decision.TRIGGER_OCR, differ.evaluateGrayFrame(solidFrame(70), 930L))
        assertEquals(FrameDiffer.State.IDLE, differ.state)
    }
}
