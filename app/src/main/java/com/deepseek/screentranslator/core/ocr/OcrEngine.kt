package com.deepseek.screentranslator.core.ocr

import android.graphics.Bitmap
import com.deepseek.screentranslator.core.model.OcrBlock
import com.deepseek.screentranslator.core.model.SourceLanguage

/**
 * 本地离线 OCR 统一抽象接口。
 *
 * 默认实现为 [MlKitOcrEngine]；社区开发者可实现此接口无缝接入
 * PaddleOCR / RapidOCR（ONNX）以适配 F-Droid 纯开源构建或竖排日漫场景。
 */
interface OcrEngine {

    /**
     * 对裁剪后的屏幕图像执行离线文字识别，返回聚类合并并还原全屏坐标后的段落列表。
     *
     * @param bitmap 截屏或 ROI 裁剪图像（调用方负责在返回后 recycle）
     * @param sourceLang 源语言（用于加载对应字符集识别器）
     * @param roiOffsetX 该 bitmap 左上角在全屏中的 X 坐标偏移量
     * @param roiOffsetY 该 bitmap 左上角在全屏中的 Y 坐标偏移量
     */
    suspend fun recognize(
        bitmap: Bitmap,
        sourceLang: SourceLanguage,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0
    ): List<OcrBlock>

    /** 释放底层 OCR 模型与原生内存资源。 */
    fun close()
}
