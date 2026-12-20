package com.deepseek.screentranslator.ui.main

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.deepseek.screentranslator.service.ScreenTranslateService
import com.deepseek.screentranslator.util.PermissionHelper

/**
 * 应用主 Activity：承载 Material 3 Jetpack Compose 主页与设置页，并处理系统录屏与通知授权回调。
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val hasOverlayState = mutableStateOf(false)
    private val hasNotificationState = mutableStateOf(true)

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val startIntent = Intent(this, ScreenTranslateService::class.java).apply {
                action = ScreenTranslateService.ACTION_START
                putExtra(ScreenTranslateService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenTranslateService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, startIntent)
        } else {
            Toast.makeText(this, "未授予屏幕采集权限，无法启动翻译服务", Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationState.value = granted
        if (!granted) {
            Toast.makeText(this, "需要通知权限以维持前台翻译服务运行", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermissions()

        setContent {
            MaterialTheme {
                val config by viewModel.config.collectAsState()
                val serviceState by viewModel.serviceState.collectAsState()
                var selectedTab by remember { mutableIntStateOf(0) }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Home, contentDescription = "主页") },
                                label = { Text("主页") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                                label = { Text("设置") }
                            )
                        }
                    }
                ) { innerPadding ->
                    when (selectedTab) {
                        0 -> HomeScreen(
                            config = config,
                            serviceState = serviceState,
                            hasOverlayPermission = hasOverlayState.value,
                            hasNotificationPermission = hasNotificationState.value,
                            onRequestOverlayPermission = {
                                startActivity(PermissionHelper.createOverlayPermissionIntent(this))
                            },
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onStartService = {
                                mediaProjectionLauncher.launch(PermissionHelper.createScreenCaptureIntent(this))
                            },
                            onStopService = {
                                startService(
                                    Intent(this, ScreenTranslateService::class.java).apply {
                                        action = ScreenTranslateService.ACTION_STOP
                                    }
                                )
                            },
                            onOpenRoiSelector = {
                                startService(
                                    Intent(this, ScreenTranslateService::class.java).apply {
                                        action = ScreenTranslateService.ACTION_OPEN_ROI
                                    }
                                )
                            },
                            onClearRoi = {
                                viewModel.clearRoi()
                                Toast.makeText(this, "已恢复全屏翻译区域", Toast.LENGTH_SHORT).show()
                            },
                            onModeChange = { viewModel.updateTranslationMode(it) },
                            onNavigateToSettings = { selectedTab = 1 },
                            modifier = Modifier.padding(innerPadding)
                        )

                        1 -> SettingsScreen(
                            config = config,
                            onSaveConfig = { updated ->
                                viewModel.saveConfig(updated) {
                                    Toast.makeText(this, "配置已加密保存", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onClearCache = {
                                val removed = viewModel.clearTranslationCache()
                                Toast.makeText(this, "已清空 $removed 条本地译文缓存", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.padding(innerPadding)
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun refreshPermissions() {
        hasOverlayState.value = PermissionHelper.hasOverlayPermission(this)
        hasNotificationState.value = PermissionHelper.hasNotificationPermission(this)
    }
}
