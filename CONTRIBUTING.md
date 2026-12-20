# 贡献与二次扩展指南 (Contributing Guide)

欢迎向 **DeepSeek 实时屏幕翻译 (Android)** 提交 Issue 与 Pull Request！本项目采用面向接口设计，方便社区无痛扩展新的 OCR 引擎或翻译引擎。

## 1. 扩展自定义 OCR 引擎（例如 RapidOCR / PaddleOCR ONNX）

默认 OCR 实现为 Google ML Kit（`MlKitOcrEngine`）。若需构建纯开源 F-Droid 分支或优化竖排日漫识别，只需：

1. 在 `com.deepseek.screentranslator.core.ocr` 下新建实现类，实现 `OcrEngine` 接口：
   ```kotlin
   class RapidOcrEngine : OcrEngine {
       override suspend fun recognize(
           bitmap: Bitmap,
           sourceLang: SourceLanguage,
           roiOffsetX: Int,
           roiOffsetY: Int
       ): List<OcrBlock> {
           // 1. 运行本地推理并提取 RawTextLine
           // 2. 复用 TextBlockMerger.mergeAndFilter(...) 完成聚类、噪点过滤与边缘吸色
       }

       override fun close() {
           // 释放原生 ONNX Runtime 会话
       }
   }
   ```
2. 在 `App.kt` 中替换 `ocrEngineFactory = { RapidOcrEngine() }`（或新增设置项动态切换）。

## 2. 扩展自定义翻译引擎

若需接入本地离线 NMT 或非 OpenAI 协议的大模型：

1. 实现 `com.deepseek.screentranslator.core.translate.TranslatorEngine` 接口的 `translateBatch`、`translateStream`、`cancelCurrent` 与 `clearContext` 方法；
2. 在 `App.kt` 中替换 `translatorEngineFactory`。

## 3. 提交前本地检查

请确保在提交 PR 前执行以下检查，保证与 CI 流水线一致：

```bash
./gradlew lint testDebugUnitTest assembleDebug
```
