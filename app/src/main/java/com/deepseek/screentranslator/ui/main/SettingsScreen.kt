package com.deepseek.screentranslator.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.GlossaryEntry
import com.deepseek.screentranslator.core.model.SourceLanguage
import com.deepseek.screentranslator.core.model.TargetLanguage
import kotlin.math.roundToInt

/**
 * 设置页：配置加密 API Key、自定义 Base URL / 模型名、源/目标语言、防抖采样参数及自定义术语表。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    config: AppConfig,
    onSaveConfig: (AppConfig) -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    var apiKey by remember { mutableStateOf(config.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(config.baseUrl) }
    var modelName by remember { mutableStateOf(config.modelName) }
    var sourceLang by remember { mutableStateOf(config.sourceLanguage) }
    var targetLang by remember { mutableStateOf(config.targetLanguage) }
    var sampleIntervalMs by remember { mutableLongStateOf(config.sampleIntervalMs) }
    var diffThreshold by remember { mutableDoubleStateOf(config.diffThreshold) }
    var stableDelayMs by remember { mutableLongStateOf(config.stableDelayMs) }
    var contextWindowTurns by remember { mutableIntStateOf(config.contextWindowTurns) }

    val glossaryList = remember { mutableStateListOf<GlossaryEntry>() }
    var newTermSource by remember { mutableStateOf("") }
    var newTermTarget by remember { mutableStateOf("") }

    LaunchedEffect(config) {
        apiKey = config.apiKey
        baseUrl = config.baseUrl
        modelName = config.modelName
        sourceLang = config.sourceLanguage
        targetLang = config.targetLanguage
        sampleIntervalMs = config.sampleIntervalMs
        diffThreshold = config.diffThreshold
        stableDelayMs = config.stableDelayMs
        contextWindowTurns = config.contextWindowTurns
        glossaryList.clear()
        glossaryList.addAll(config.glossary)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "引擎与参数设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        // 1. DeepSeek / OpenAI 兼容接口配置
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "大模型 API 配置（BYOK 加密存储）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key（Android Keystore AES-256-GCM 加密）") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "切换显示密钥"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL（默认 DeepSeek，兼容 OpenAI 协议 / 本地 Ollama）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    onClick = {
                        baseUrl = AppConfig.DEFAULT_BASE_URL
                        modelName = AppConfig.DEFAULT_MODEL_NAME
                    }
                ) {
                    Text("恢复 DeepSeek 官方默认配置")
                }

                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("Model Name（默认 deepseek-flash 非思考模式）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 2. 源语言与目标语言
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "识别与翻译语言",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text("屏幕源语言（自动切换本地 ML Kit 模型）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = sourceLang == lang,
                            onClick = { sourceLang = lang },
                            label = { Text(lang.displayName) }
                        )
                    }
                }

                Text("目标译文语言", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TargetLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = targetLang == lang,
                            onClick = { targetLang = lang },
                            label = { Text(lang.displayName) }
                        )
                    }
                }
            }
        }

        // 3. 帧差防抖与采样调优
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "实时防抖与省流调优",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Text("采样周期：${sampleIntervalMs} ms", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = sampleIntervalMs.toFloat(),
                    onValueChange = { sampleIntervalMs = (it / 50f).roundToInt() * 50L },
                    valueRange = 250f..1000f
                )

                Text("帧差阈值 (MAD)：${"%.1f".format(diffThreshold)}", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = diffThreshold.toFloat(),
                    onValueChange = { diffThreshold = (it * 2f).roundToInt() / 2.0 },
                    valueRange = 2f..20f
                )

                Text("画面稳定等待时长：${stableDelayMs} ms", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = stableDelayMs.toFloat(),
                    onValueChange = { stableDelayMs = (it / 20f).roundToInt() * 20L },
                    valueRange = 140f..600f
                )

                Text("对话上下文滑动窗口：$contextWindowTurns 轮", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = contextWindowTurns.toFloat(),
                    onValueChange = { contextWindowTurns = it.roundToInt() },
                    valueRange = 0f..5f,
                    steps = 4
                )
            }
        }

        // 4. 用户自定义术语表（Glossary）
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "自定义术语表（人名 / 专有名词）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newTermSource,
                        onValueChange = { newTermSource = it },
                        label = { Text("原文") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = newTermTarget,
                        onValueChange = { newTermTarget = it },
                        label = { Text("译文") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (newTermSource.isNotBlank() && newTermTarget.isNotBlank()) {
                                glossaryList.add(GlossaryEntry(newTermSource.trim(), newTermTarget.trim()))
                                newTermSource = ""
                                newTermTarget = ""
                            }
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "添加术语")
                    }
                }

                glossaryList.forEachIndexed { index, entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${entry.source} → ${entry.target}", style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { glossaryList.removeAt(index) }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除术语")
                        }
                    }
                }
            }
        }

        // 5. 保存与清缓存操作
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onClearCache,
                modifier = Modifier.weight(1f)
            ) {
                Text("清空本地缓存")
            }
            Button(
                onClick = {
                    onSaveConfig(
                        config.copy(
                            apiKey = apiKey.trim(),
                            baseUrl = baseUrl.trim().ifBlank { AppConfig.DEFAULT_BASE_URL },
                            modelName = modelName.trim().ifBlank { AppConfig.DEFAULT_MODEL_NAME },
                            sourceLanguage = sourceLang,
                            targetLanguage = targetLang,
                            sampleIntervalMs = sampleIntervalMs,
                            diffThreshold = diffThreshold,
                            stableDelayMs = stableDelayMs,
                            contextWindowTurns = contextWindowTurns,
                            glossary = glossaryList.toList()
                        )
                    )
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("保存配置")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
