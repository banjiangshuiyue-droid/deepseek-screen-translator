package com.deepseek.screentranslator.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.deepseek.screentranslator.App
import com.deepseek.screentranslator.R
import com.deepseek.screentranslator.core.capture.FrameDiffer
import com.deepseek.screentranslator.core.capture.ScreenCapturer
import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.OcrBlock
import com.deepseek.screentranslator.core.model.RoiRect
import com.deepseek.screentranslator.core.model.TranslatedBlock
import com.deepseek.screentranslator.core.model.TranslationMode
import com.deepseek.screentranslator.core.ocr.OcrEngine
import com.deepseek.screentranslator.core.translate.TranslationException
import com.deepseek.screentranslator.core.translate.TranslatorEngine
import com.deepseek.screentranslator.ui.main.MainActivity
import com.deepseek.screentranslator.ui.overlay.FloatingBallView
import com.deepseek.screentranslator.ui.overlay.RoiSelectorView
import com.deepseek.screentranslator.ui.overlay.SubtitleBoxView
import com.deepseek.screentranslator.ui.overlay.TranslationOverlayView
import com.deepseek.screentranslator.util.ColorSampler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 实时屏幕翻译前台服务。
 *
 * 严格遵循 Android 14 / 15 录屏规范：
 * 1. 先调用 startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)，再获取 MediaProjection；
 * 2. 统一编排 ScreenCapturer -> FrameDiffer -> OcrEngine -> TranslationCache -> TranslatorEngine -> Overlay 流水线；
 * 3. 在 onConfigurationChanged 中重建 VirtualDisplay 适配横竖屏切换；
 * 4. 在 MediaProjection.Callback.onStop() 时安全销毁全部协程与悬浮窗。
 */
class ScreenTranslateService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var windowManager: WindowManager
    private lateinit var ocrEngine: OcrEngine
    private lateinit var translatorEngine: TranslatorEngine
    private val frameDiffer = FrameDiffer()

    private var screenCapturer: ScreenCapturer? = null
    private var overlayView: TranslationOverlayView? = null
    private var subtitleBoxView: SubtitleBoxView? = null
    private var floatingBallView: FloatingBallView? = null
    private var roiSelectorView: RoiSelectorView? = null

    @Volatile
    private var currentConfig: AppConfig = AppConfig()

    @Volatile
    private var isAutoTranslating: Boolean = false

    @Volatile
    private var rateLimitBackoffUntilMs: Long = 0L

    private var autoLoopJob: Job? = null
    private var translateJob: Job? = null
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ocrEngine = App.instance.ocrEngineFactory()
        translatorEngine = App.instance.translatorEngineFactory()
        lastOrientation = resources.configuration.orientation

        observeConfigChanges()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_OPEN_ROI -> {
                showRoiSelector()
                return START_STICKY
            }

            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                // Android 14/15 强约束：获取 MediaProjection 前必须先启动带 mediaProjection 类型的前台服务
                startForegroundCompat()

                val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = projectionManager.getMediaProjection(resultCode, resultData)
                if (projection == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                screenCapturer?.release()
                screenCapturer = ScreenCapturer(
                    context = this,
                    mediaProjection = projection,
                    onSessionStopped = {
                        serviceScope.launch(Dispatchers.Main) {
                            showToast("系统已停止录屏会话，翻译服务已关闭")
                            stopSelf()
                        }
                    }
                )

                attachOverlayViews()
                App.instance.updateServiceState {
                    it.copy(
                        isRunning = true,
                        isAutoTranslating = false,
                        statusMessage = "服务已就绪（单击悬浮球单译 / 长按实时）",
                        errorBanner = null
                    )
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation
            screenCapturer?.recreateForCurrentDisplay()
            frameDiffer.reset()
            App.instance.translationCache.resetLastFrame()
            overlayView?.clear()
        }
    }

    override fun onDestroy() {
        autoLoopJob?.cancel()
        translateJob?.cancel()
        translatorEngine.cancelCurrent()
        screenCapturer?.release()
        screenCapturer = null
        ocrEngine.close()
        detachOverlayViews()
        serviceScope.cancel()
        App.instance.updateServiceState {
            it.copy(
                isRunning = false,
                isAutoTranslating = false,
                statusMessage = "未启动"
            )
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeConfigChanges() {
        serviceScope.launch {
            App.instance.keyStoreManager.configFlow.collectLatest { config ->
                currentConfig = config
                frameDiffer.diffThreshold = config.diffThreshold
                frameDiffer.stableDelayMs = config.stableDelayMs
                withContext(Dispatchers.Main) {
                    syncModeViews(config.translationMode)
                }
            }
        }
    }

    private fun startForegroundCompat() {
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenTranslateService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_vector)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(0, getString(R.string.notification_action_stop), stopPending)
            .build()
    }

    private fun attachOverlayViews() {
        if (overlayView == null) {
            overlayView = TranslationOverlayView(this).also { view ->
                runCatching { windowManager.addView(view, TranslationOverlayView.createLayoutParams()) }
            }
        }
        if (floatingBallView == null) {
            floatingBallView = FloatingBallView(
                context = this,
                windowManager = windowManager,
                onSingleTap = { triggerOneShotTranslate() },
                onLongPress = { toggleAutoTranslate() },
                onDoubleTap = { showRoiSelector() }
            ).also { ball ->
                runCatching { windowManager.addView(ball, ball.layoutParams) }
            }
        }
        syncModeViews(currentConfig.translationMode)
    }

    private fun syncModeViews(mode: TranslationMode) {
        if (floatingBallView == null) return
        when (mode) {
            TranslationMode.IN_PLACE_OVERLAY -> {
                subtitleBoxView?.let { box ->
                    runCatching { windowManager.removeView(box) }
                    subtitleBoxView = null
                }
            }

            TranslationMode.SUBTITLE_BOX -> {
                overlayView?.clear()
                if (subtitleBoxView == null) {
                    subtitleBoxView = SubtitleBoxView(this, windowManager).also { box ->
                        runCatching { windowManager.addView(box, box.layoutParams) }
                    }
                }
            }
        }
    }

    private fun detachOverlayViews() {
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        subtitleBoxView?.let { runCatching { windowManager.removeView(it) } }
        subtitleBoxView = null
        floatingBallView?.let { runCatching { windowManager.removeView(it) } }
        floatingBallView = null
        roiSelectorView?.let { runCatching { windowManager.removeView(it) } }
        roiSelectorView = null
    }

    private fun showRoiSelector() {
        if (roiSelectorView != null) return
        val selector = RoiSelectorView(
            context = this,
            initialRoi = currentConfig.roiRect,
            onConfirm = { newRoi: RoiRect? ->
                dismissRoiSelector()
                frameDiffer.reset()
                App.instance.translationCache.resetLastFrame()
                overlayView?.clear()
                serviceScope.launch {
                    App.instance.keyStoreManager.saveRoiRect(newRoi)
                    withContext(Dispatchers.Main) {
                        val tip = if (newRoi != null) "已锁定选区翻译区域" else "已恢复全屏翻译"
                        showToast(tip)
                    }
                }
            },
            onCancel = { dismissRoiSelector() }
        )
        roiSelectorView = selector
        runCatching { windowManager.addView(selector, RoiSelectorView.createLayoutParams()) }
    }

    private fun dismissRoiSelector() {
        roiSelectorView?.let { runCatching { windowManager.removeView(it) } }
        roiSelectorView = null
    }

    private fun toggleAutoTranslate() {
        isAutoTranslating = !isAutoTranslating
        floatingBallView?.updateVisualState(autoTranslating = isAutoTranslating, busy = false)

        if (isAutoTranslating) {
            frameDiffer.reset()
            startAutoLoop()
            showToast("已开启实时自动翻译")
            App.instance.updateServiceState {
                it.copy(isAutoTranslating = true, statusMessage = "实时自动翻译中")
            }
        } else {
            autoLoopJob?.cancel()
            autoLoopJob = null
            showToast("已暂停实时自动翻译")
            App.instance.updateServiceState {
                it.copy(isAutoTranslating = false, statusMessage = "已暂停自动采样（可单击单次翻译）")
            }
        }
    }

    private fun startAutoLoop() {
        autoLoopJob?.cancel()
        autoLoopJob = serviceScope.launch {
            while (isActive && isAutoTranslating) {
                val now = System.currentTimeMillis()
                if (now < rateLimitBackoffUntilMs) {
                    delay(500L)
                    continue
                }

                val config = currentConfig
                val frame = screenCapturer?.captureFrame(config.roiRect)
                if (frame != null) {
                    val decision = try {
                        frameDiffer.evaluateBitmap(frame.bitmap, now)
                    } catch (_: Throwable) {
                        FrameDiffer.Decision.IGNORE
                    }

                    if (decision == FrameDiffer.Decision.TRIGGER_OCR) {
                        processCapturedFrame(
                            bitmap = frame.bitmap,
                            offsetX = frame.offsetX,
                            offsetY = frame.offsetY,
                            config = config,
                            forceTranslate = false
                        )
                    } else {
                        if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                    }
                }

                delay(config.sampleIntervalMs.coerceIn(250L, 1500L))
            }
        }
    }

    private fun triggerOneShotTranslate() {
        serviceScope.launch {
            val config = currentConfig
            val frame = screenCapturer?.captureFrame(config.roiRect)
            if (frame == null) {
                withContext(Dispatchers.Main) { showToast("未能获取当前屏幕画面，请稍后重试") }
                return@launch
            }
            App.instance.translationCache.resetLastFrame()
            processCapturedFrame(
                bitmap = frame.bitmap,
                offsetX = frame.offsetX,
                offsetY = frame.offsetY,
                config = config,
                forceTranslate = true
            )
        }
    }

    private suspend fun processCapturedFrame(
        bitmap: android.graphics.Bitmap,
        offsetX: Int,
        offsetY: Int,
        config: AppConfig,
        forceTranslate: Boolean
    ) {
        val startMs = System.currentTimeMillis()
        val ocrBlocks: List<OcrBlock> = try {
            ocrEngine.recognize(bitmap, config.sourceLanguage, offsetX, offsetY)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            // 严格防 OOM：OCR 与吸色完成后立即回收裁剪 Bitmap
            if (!bitmap.isRecycled) bitmap.recycle()
        }

        if (ocrBlocks.isEmpty()) {
            withContext(Dispatchers.Main) {
                if (config.translationMode == TranslationMode.IN_PLACE_OVERLAY) {
                    overlayView?.clear()
                }
            }
            return
        }

        val combinedText = ocrBlocks.joinToString("\n") { it.text }
        val cache = App.instance.translationCache
        if (!forceTranslate && cache.isDuplicateOfLastFrame(combinedText)) {
            return
        }

        // 取消上一个仍在途的翻译任务，防止乱序覆盖
        translateJob?.cancel()
        translatorEngine.cancelCurrent()

        translateJob = serviceScope.launch {
            withContext(Dispatchers.Main) {
                floatingBallView?.updateVisualState(autoTranslating = isAutoTranslating, busy = true)
            }
            try {
                when (config.translationMode) {
                    TranslationMode.IN_PLACE_OVERLAY -> {
                        executeBatchOverlayTranslation(ocrBlocks, combinedText, config, startMs)
                    }

                    TranslationMode.SUBTITLE_BOX -> {
                        executeStreamSubtitleTranslation(combinedText, config, startMs)
                    }
                }
            } catch (_: CancellationException) {
                // 新帧到达主动取消旧请求，正常忽略
            } catch (e: TranslationException.RateLimited) {
                // 429 指数退避暂停自动采样 4 秒
                rateLimitBackoffUntilMs = System.currentTimeMillis() + 4_000L
                reportTranslationError(e.message ?: "触发 API 限流，已暂停 4 秒")
            } catch (e: TranslationException) {
                reportTranslationError(e.message ?: "翻译失败")
            } catch (e: Throwable) {
                reportTranslationError("翻译异常: ${e.message ?: "未知错误"}")
            } finally {
                withContext(Dispatchers.Main) {
                    floatingBallView?.updateVisualState(autoTranslating = isAutoTranslating, busy = false)
                }
            }
        }
    }

    private suspend fun executeBatchOverlayTranslation(
        ocrBlocks: List<OcrBlock>,
        combinedText: String,
        config: AppConfig,
        startMs: Long
    ) {
        val cache = App.instance.translationCache
        val resolvedMap = mutableMapOf<Int, String>()
        val uncachedBlocks = mutableListOf<OcrBlock>()
        var cacheHits = 0

        for (block in ocrBlocks) {
            val hit = cache.get(config.targetLanguage, block.text)
            if (hit != null) {
                resolvedMap[block.id] = hit
                cacheHits++
            } else {
                uncachedBlocks.add(block)
            }
        }

        var apiCalled = 0
        if (uncachedBlocks.isNotEmpty()) {
            val remoteResult = translatorEngine.translateBatch(uncachedBlocks, config)
            apiCalled = 1
            for (block in uncachedBlocks) {
                val translated = remoteResult[block.id]
                if (!translated.isNullOrBlank()) {
                    resolvedMap[block.id] = translated
                    cache.put(config.targetLanguage, block.text, translated)
                }
            }
        }

        cache.markFrameTranslated(combinedText)

        val renderedBlocks = ocrBlocks.mapNotNull { block ->
            val translated = resolvedMap[block.id] ?: return@mapNotNull null
            val bg = if (block.estimatedBgColor != 0) block.estimatedBgColor else 0xE61A202C.toInt()
            val fg = ColorSampler.chooseAdaptiveTextColor(bg)
            TranslatedBlock(
                id = block.id,
                originalText = block.text,
                translatedText = translated,
                boundingBox = block.boundingBox,
                backgroundColor = bg,
                textColor = fg
            )
        }

        val latencyMs = System.currentTimeMillis() - startMs
        withContext(Dispatchers.Main) {
            overlayView?.updateBlocks(renderedBlocks)
        }
        App.instance.updateServiceState {
            it.copy(
                lastLatencyMs = latencyMs,
                cacheHitCount = it.cacheHitCount + cacheHits,
                apiRequestCount = it.apiRequestCount + apiCalled,
                errorBanner = null
            )
        }
    }

    private suspend fun executeStreamSubtitleTranslation(
        combinedText: String,
        config: AppConfig,
        startMs: Long
    ) {
        val cache = App.instance.translationCache
        val cached = cache.get(config.targetLanguage, combinedText)
        if (cached != null) {
            cache.markFrameTranslated(combinedText)
            withContext(Dispatchers.Main) { subtitleBoxView?.updateText(cached) }
            App.instance.updateServiceState {
                it.copy(
                    lastLatencyMs = System.currentTimeMillis() - startMs,
                    cacheHitCount = it.cacheHitCount + 1,
                    errorBanner = null
                )
            }
            return
        }

        val finalText = translatorEngine.translateStream(combinedText, config) { partial ->
            serviceScope.launch(Dispatchers.Main) {
                subtitleBoxView?.updateText(partial)
            }
        }

        if (finalText.isNotBlank()) {
            cache.put(config.targetLanguage, combinedText, finalText)
            cache.markFrameTranslated(combinedText)
            withContext(Dispatchers.Main) { subtitleBoxView?.updateText(finalText) }
        }
        App.instance.updateServiceState {
            it.copy(
                lastLatencyMs = System.currentTimeMillis() - startMs,
                apiRequestCount = it.apiRequestCount + 1,
                errorBanner = null
            )
        }
    }

    private suspend fun reportTranslationError(message: String) {
        App.instance.updateServiceState { it.copy(errorBanner = message) }
        withContext(Dispatchers.Main) { showToast(message) }
    }

    private fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION_START = "com.deepseek.screentranslator.action.START"
        const val ACTION_STOP = "com.deepseek.screentranslator.action.STOP"
        const val ACTION_OPEN_ROI = "com.deepseek.screentranslator.action.OPEN_ROI"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "screen_translate_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
