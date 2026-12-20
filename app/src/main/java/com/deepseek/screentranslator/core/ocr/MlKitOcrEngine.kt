package com.deepseek.screentranslator.core.ocr

import android.graphics.Bitmap
import com.deepseek.screentranslator.core.model.IntRect
import com.deepseek.screentranslator.core.model.OcrBlock
import com.deepseek.screentranslator.core.model.SourceLanguage
import com.deepseek.screentranslator.util.ColorSampler
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

/**
 * 默认离线 OCR 引擎实现：Google ML Kit Text Recognition v2。
 * 支持 Latin / Chinese / Japanese / Korean，按需懒加载识别器并在原图回收前完成边缘吸色。
 */
class MlKitOcrEngine : OcrEngine {

    private val recognizers = ConcurrentHashMap<SourceLanguage, TextRecognizer>()

    private fun getOrCreateRecognizer(sourceLang: SourceLanguage): TextRecognizer {
        return recognizers.computeIfAbsent(sourceLang) { lang ->
            when (lang) {
                SourceLanguage.ENGLISH -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                SourceLanguage.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                SourceLanguage.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                SourceLanguage.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            }
        }
    }

    override suspend fun recognize(
        bitmap: Bitmap,
        sourceLang: SourceLanguage,
        roiOffsetX: Int,
        roiOffsetY: Int
    ): List<OcrBlock> {
        if (bitmap.isRecycled) return emptyList()

        val recognizer = getOrCreateRecognizer(sourceLang)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val result = recognizer.process(inputImage).await()

        val rawLines = mutableListOf<RawTextLine>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val rect = line.boundingBox ?: continue
                rawLines.add(
                    RawTextLine(
                        text = line.text,
                        localBox = IntRect.fromAndroidRect(rect)
                    )
                )
            }
        }

        val joinWithSpace = sourceLang == SourceLanguage.ENGLISH
        return TextBlockMerger.mergeAndFilter(
            rawLines = rawLines,
            roiOffsetX = roiOffsetX,
            roiOffsetY = roiOffsetY,
            joinWithSpace = joinWithSpace,
            bgColorProvider = { localBox ->
                ColorSampler.sampleEdgeMedianColor(bitmap, localBox)
            }
        )
    }

    override fun close() {
        recognizers.values.forEach { recognizer ->
            runCatching { recognizer.close() }
        }
        recognizers.clear()
    }
}
