package com.deepseek.screentranslator.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.ServiceRuntimeState
import com.deepseek.screentranslator.core.model.TranslationMode

/**
 * 主界面：权限状态检查、翻译服务启停、展示模式切换、ROI 选区管理与实时状态监控。
 */
@Composable
fun HomeScreen(
    config: AppConfig,
    serviceState: ServiceRuntimeState,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onOpenRoiSelector: () -> Unit,
    onClearRoi: () -> Unit,
    onModeChange: (TranslationMode) -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasApiKey = config.apiKey.isNotBlank()
    val canStart = hasOverlayPermission && hasNotificationPermission && hasApiKey

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "DeepSeek 实时屏幕翻译",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "本地离线 OCR + DeepSeek API + 原位穿透悬浮窗（零遥测 / BYOK）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (!serviceState.errorBanner.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = serviceState.errorBanner,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        // 1. 权限与配置检查卡片
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "启动前检查",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                CheckItemRow(
                    title = "悬浮窗权限 (SYSTEM_ALERT_WINDOW)",
                    granted = hasOverlayPermission,
                    actionLabel = "去开启",
                    onAction = onRequestOverlayPermission
                )
                CheckItemRow(
                    title = "前台服务通知权限 (Android 13+)",
                    granted = hasNotificationPermission,
                    actionLabel = "去授权",
                    onAction = onRequestNotificationPermission
                )
                CheckItemRow(
                    title = "DeepSeek / OpenAI API Key",
                    granted = hasApiKey,
                    actionLabel = "去填写",
                    onAction = onNavigateToSettings
                )
            }
        }

        // 2. 启动 / 停止控制按钮
        if (serviceState.isRunning) {
            Button(
                onClick = onStopService,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("停止实时屏幕翻译服务")
            }
        } else {
            Button(
                onClick = onStartService,
                enabled = canStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (canStart) "授权录屏并启动悬浮球" else "请先完成上方权限与 API Key 配置")
            }
        }

        // 3. 模式与 ROI 选区快捷控制
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "翻译模式与区域",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TranslationMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.translationMode == mode,
                            onClick = { onModeChange(mode) },
                            label = {
                                Text(
                                    if (mode == TranslationMode.IN_PLACE_OVERLAY) "原位覆盖" else "字幕框 (SSE)"
                                )
                            }
                        )
                    }
                }

                val roiDesc = config.roiRect?.takeIf { it.isValid }?.let {
                    "已锁定 ROI：(${it.left}, ${it.top}) - (${it.right}, ${it.bottom})，${it.width}×${it.height}px"
                } ?: "当前范围：全屏翻译（自动剔除状态栏与导航栏）"

                Text(
                    text = roiDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenRoiSelector,
                        enabled = serviceState.isRunning
                    ) {
                        Icon(Icons.Default.CropFree, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("框选翻译区域")
                    }
                    if (config.roiRect != null) {
                        TextButton(onClick = onClearRoi) {
                            Text("恢复全屏")
                        }
                    }
                }
            }
        }

        // 4. 运行遥测与手势提示
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "运行状态",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text("状态：${serviceState.statusMessage}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "语言：${config.sourceLanguage.displayName} → ${config.targetLanguage.displayName} | 模型：${config.modelName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "最近延迟：${serviceState.lastLatencyMs?.let { "${it} ms" } ?: "--"}  |  缓存命中：${serviceState.cacheHitCount}  |  API 调用：${serviceState.apiRequestCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "悬浮球手势：单击 = 单次翻译 ｜ 长按 = 开启/暂停实时翻译 ｜ 双击 = 框选 ROI 区域",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun CheckItemRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.width(8.dp))
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
        }
        if (!granted) {
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        } else {
            Text(
                text = "已就绪",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
