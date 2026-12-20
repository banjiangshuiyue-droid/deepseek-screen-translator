package com.deepseek.screentranslator.core.ocr

import com.deepseek.screentranslator.core.model.IntRect
import com.deepseek.screentranslator.core.model.OcrBlock
import kotlin.math.max
import kotlin.math.min

/**
 * OCR 原始识别行（局部坐标，尚未合并为自然段落）。
 */
data class RawTextLine(
    val text: String,
    val localBox: IntRect
)

/**
 * 文本块坐标聚类合并器与噪点过滤器。
 *
 * 算法规范：
 * 1. 按中心点 Y 坐标排序；
 * 2. 若相邻两行垂直间距 < 平均行高的 0.6 倍，且水平投影存在重叠（或横向间距 < 1.5 倍平均字符宽度），
 *    则合并为同一自然段落，边界框取两者的 [IntRect.union]；
 * 3. 过滤空字符串、纯数字/纯标点以及长度为 1 的无意义符号噪点；
 * 4. 将局部坐标加上 (roiOffsetX, roiOffsetY) 还原为全屏绝对坐标。
 */
object TextBlockMerger {

    private const val VERTICAL_GAP_RATIO = 0.6f
    private const val HORIZONTAL_GAP_CHAR_RATIO = 1.5f

    /** 纯数字、空白或标点符号正则（不含任何中/日/韩/拉丁字母） */
    private val NOISE_ONLY_REGEX = Regex("^[\\d\\s\\p{P}\\p{S}]+$")

    /**
     * 过滤噪点、执行坐标聚类合并，并还原全屏坐标。
     *
     * @param rawLines OCR 原始行列表（相对于裁剪图左上角的局部坐标）
     * @param roiOffsetX ROI 区域在全屏中的 X 偏移
     * @param roiOffsetY ROI 区域在全屏中的 Y 偏移
     * @param joinWithSpace 合并多行时是否插入空格（英文等拉丁语系建议为 true，中日韩可为 false）
     * @param bgColorProvider 可选回调：传入合并后的局部坐标，采样并返回背景色
     */
    fun mergeAndFilter(
        rawLines: List<RawTextLine>,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0,
        joinWithSpace: Boolean = true,
        bgColorProvider: ((localBox: IntRect) -> Int)? = null
    ): List<OcrBlock> {
        val cleaned = rawLines
            .map { it.copy(text = it.text.trim()) }
            .filter { !isNoise(it.text) && it.localBox.width > 0 && it.localBox.height > 0 }
            .sortedWith(compareBy<RawTextLine> { it.localBox.centerY }.thenBy { it.localBox.left })

        if (cleaned.isEmpty()) return emptyList()

        data class MutableCluster(
            val lines: MutableList<RawTextLine>,
            var box: IntRect,
            var avgLineHeight: Float
        )

        val clusters = mutableListOf<MutableCluster>()

        for (line in cleaned) {
            val targetCluster = clusters.firstOrNull { cluster ->
                shouldMerge(cluster.box, cluster.avgLineHeight, cluster.lines.last(), line)
            }
            if (targetCluster != null) {
                targetCluster.lines.add(line)
                targetCluster.box = targetCluster.box.union(line.localBox)
                targetCluster.avgLineHeight = targetCluster.lines.map { it.localBox.height }.average().toFloat()
            } else {
                clusters.add(
                    MutableCluster(
                        lines = mutableListOf(line),
                        box = line.localBox,
                        avgLineHeight = line.localBox.height.toFloat()
                    )
                )
            }
        }

        val separator = if (joinWithSpace) " " else ""
        return clusters.mapIndexedNotNull { index, cluster ->
            val mergedText = cluster.lines
                .sortedWith(compareBy<RawTextLine> { it.localBox.top }.thenBy { it.localBox.left })
                .joinToString(separator) { it.text }
                .replace(Regex("\\s+"), " ")
                .trim()

            if (isNoise(mergedText)) {
                null
            } else {
                val bgColor = bgColorProvider?.invoke(cluster.box) ?: 0
                OcrBlock(
                    id = index,
                    text = mergedText,
                    boundingBox = cluster.box.offset(roiOffsetX, roiOffsetY),
                    estimatedBgColor = bgColor
                )
            }
        }
    }

    /**
     * 判断文本是否为无效噪点（空串、纯数字/标点、或单字符无意义符号）。
     */
    fun isNoise(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (NOISE_ONLY_REGEX.matches(trimmed)) return true
        if (trimmed.length == 1 && !trimmed[0].isLetter()) return true
        return false
    }

    private fun shouldMerge(
        clusterBox: IntRect,
        avgLineHeight: Float,
        lastLine: RawTextLine,
        candidate: RawTextLine
    ): Boolean {
        val candidateBox = candidate.localBox
        val referenceHeight = ((avgLineHeight + candidateBox.height) / 2f).coerceAtLeast(1f)

        // 垂直间距：允许轻微重叠（负值）或小于 0.6 倍平均行高
        val verticalGap = candidateBox.top - clusterBox.bottom
        val isVerticallyClose = verticalGap <= referenceHeight * VERTICAL_GAP_RATIO &&
            candidateBox.top >= clusterBox.top - referenceHeight * 0.5f

        if (!isVerticallyClose) return false

        // 水平投影是否重叠
        val overlapLeft = max(clusterBox.left, candidateBox.left)
        val overlapRight = min(clusterBox.right, candidateBox.right)
        if (overlapRight > overlapLeft) return true

        // 无重叠时检查横向间距是否小于 1.5 倍估算字符宽度
        val horizontalGap = max(0, overlapLeft - overlapRight)
        val estimatedCharWidth = estimateCharWidth(lastLine, candidate)
        return horizontalGap <= estimatedCharWidth * HORIZONTAL_GAP_CHAR_RATIO
    }

    private fun estimateCharWidth(a: RawTextLine, b: RawTextLine): Float {
        val lenA = a.text.length.coerceAtLeast(1)
        val lenB = b.text.length.coerceAtLeast(1)
        val cwA = a.localBox.width.toFloat() / lenA
        val cwB = b.localBox.width.toFloat() / lenB
        return ((cwA + cwB) / 2f).coerceAtLeast(4f)
    }
}
