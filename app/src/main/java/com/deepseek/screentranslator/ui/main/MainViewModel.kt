package com.deepseek.screentranslator.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.deepseek.screentranslator.App
import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.ServiceRuntimeState
import com.deepseek.screentranslator.core.model.TranslationMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 主界面与设置页共享 ViewModel：负责读写加密配置、观测服务状态与清理缓存。
 */
class MainViewModel : ViewModel() {

    private val keyStoreManager = App.instance.keyStoreManager

    val config: StateFlow<AppConfig> = keyStoreManager.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppConfig()
    )

    val serviceState: StateFlow<ServiceRuntimeState> = App.instance.serviceState

    fun saveConfig(newConfig: AppConfig, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            keyStoreManager.saveConfig(newConfig)
            onSaved()
        }
    }

    fun updateTranslationMode(mode: TranslationMode) {
        viewModelScope.launch {
            keyStoreManager.saveTranslationMode(mode)
        }
    }

    fun clearRoi() {
        viewModelScope.launch {
            keyStoreManager.saveRoiRect(null)
        }
    }

    fun clearTranslationCache(): Int {
        val count = App.instance.translationCache.size()
        App.instance.translationCache.clearAll()
        return count
    }
}
