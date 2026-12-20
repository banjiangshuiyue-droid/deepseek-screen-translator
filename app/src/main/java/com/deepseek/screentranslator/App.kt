package com.deepseek.screentranslator

import android.app.Application
import com.deepseek.screentranslator.core.model.ServiceRuntimeState
import com.deepseek.screentranslator.core.ocr.MlKitOcrEngine
import com.deepseek.screentranslator.core.ocr.OcrEngine
import com.deepseek.screentranslator.core.security.KeyStoreManager
import com.deepseek.screentranslator.core.translate.DeepSeekTranslator
import com.deepseek.screentranslator.core.translate.TranslationCache
import com.deepseek.screentranslator.core.translate.TranslatorEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Application 入口：提供轻量级手动依赖容器，保持架构清晰且便于社区二次扩展。
 */
class App : Application() {

    lateinit var keyStoreManager: KeyStoreManager
        private set

    lateinit var translationCache: TranslationCache
        private set

    /** 可插拔 OCR 引擎工厂（默认 Google ML Kit，可无缝替换为 RapidOCR/ONNX） */
    var ocrEngineFactory: () -> OcrEngine = { MlKitOcrEngine() }

    /** 可插拔翻译引擎工厂（默认 DeepSeek API，兼容任意 OpenAI 协议端点） */
    var translatorEngineFactory: () -> TranslatorEngine = { DeepSeekTranslator() }

    private val _serviceState = MutableStateFlow(ServiceRuntimeState())
    val serviceState: StateFlow<ServiceRuntimeState> = _serviceState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        instance = this
        keyStoreManager = KeyStoreManager(this)
        translationCache = TranslationCache(maxEntries = 800)
    }

    fun updateServiceState(transform: (ServiceRuntimeState) -> ServiceRuntimeState) {
        _serviceState.value = transform(_serviceState.value)
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
