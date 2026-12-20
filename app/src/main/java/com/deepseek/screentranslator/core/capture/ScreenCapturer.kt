package com.deepseek.screentranslator.core.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.deepseek.screentranslator.core.model.RoiRect

/**
 * 抓帧结果包装：包含裁剪后的 Bitmap 以及该区域在全屏中的左上角偏移量。
 * 调用方在完成吸色与 OCR 后，必须在 finally 块中调用 [bitmap.recycle()]。
 */
data class CapturedFrame(
    val bitmap: Bitmap,
    val offsetX: Int,
    val offsetY: Int,
    val screenWidth: Int,
    val screenHeight: Int
)

/**
 * 基于 MediaProjection + VirtualDisplay + ImageReader 的屏幕采集器。
 *
 * 工程防 OOM 规范：
 * 1. ImageReader 缓冲数固定为 2（RGBA_8888）；
 * 2. 每次 acquireLatestImage() 均在 try-finally 中强制 image.close()；
 * 3. 中间全屏 Bitmap 在裁剪出 ROI 后立即 recycle()；
 * 4. 注册 MediaProjection.Callback，在系统回收录屏会话时立即安全释放全部资源。
 */
class ScreenCapturer(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val onSessionStopped: () -> Unit
) {

    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val lock = Any()

    @Volatile
    private var isStopped = false

    var screenWidth: Int = 0
        private set
    var screenHeight: Int = 0
        private set
    var screenDpi: Int = 0
        private set

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            release()
            onSessionStopped()
        }
    }

    init {
        mediaProjection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        recreateForCurrentDisplay()
    }

    /**
     * 按当前屏幕分辨率与 DPI 创建或重建 VirtualDisplay 与 ImageReader（用于初始化及横竖屏切换）。
     */
    fun recreateForCurrentDisplay() {
        synchronized(lock) {
            if (isStopped) return
            releaseDisplayResourcesLocked()

            val metrics = resolveRealDisplayMetrics()
            screenWidth = metrics.widthPixels.coerceAtLeast(1)
            screenHeight = metrics.heightPixels.coerceAtLeast(1)
            screenDpi = metrics.densityDpi.coerceAtLeast(160)

            val reader = ImageReader.newInstance(
                screenWidth,
                screenHeight,
                PixelFormat.RGBA_8888,
                MAX_IMAGES
            )
            imageReader = reader
            virtualDisplay = mediaProjection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                screenWidth,
                screenHeight,
                screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
        }
    }

    /**
     * 抓取当前最新一帧，并根据 [roiRect] 裁剪（若未设置 ROI 则自动剔除顶部状态栏与底部导航栏）。
     * 若当前尚无可用帧，返回 null。
     */
    fun captureFrame(roiRect: RoiRect?): CapturedFrame? {
        val reader = synchronized(lock) {
            if (isStopped) return null
            imageReader
        } ?: return null

        val image = try {
            reader.acquireLatestImage()
        } catch (_: IllegalStateException) {
            null
        } ?: return null

        var fullBitmap: Bitmap? = null
        try {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            val rawWidth = image.width + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(rawWidth, image.height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)
            fullBitmap = rawBitmap

            val cropLeft: Int
            val cropTop: Int
            val cropRight: Int
            val cropBottom: Int

            if (roiRect != null && roiRect.isValid) {
                cropLeft = roiRect.left.coerceIn(0, image.width - 1)
                cropTop = roiRect.top.coerceIn(0, image.height - 1)
                cropRight = roiRect.right.coerceIn(cropLeft + 1, image.width)
                cropBottom = roiRect.bottom.coerceIn(cropTop + 1, image.height)
            } else {
                val statusBarH = getSystemBarHeight("status_bar_height")
                val navBarH = getSystemBarHeight("navigation_bar_height")
                cropLeft = 0
                cropTop = statusBarH.coerceIn(0, image.height / 4)
                cropRight = image.width
                cropBottom = (image.height - navBarH).coerceIn(cropTop + 1, image.height)
            }

            val cropWidth = (cropRight - cropLeft).coerceAtLeast(1)
            val cropHeight = (cropBottom - cropTop).coerceAtLeast(1)
            val cropped = Bitmap.createBitmap(rawBitmap, cropLeft, cropTop, cropWidth, cropHeight)

            return CapturedFrame(
                bitmap = cropped,
                offsetX = cropLeft,
                offsetY = cropTop,
                screenWidth = image.width,
                screenHeight = image.height
            )
        } finally {
            image.close()
            if (fullBitmap != null && !fullBitmap.isRecycled) {
                fullBitmap.recycle()
            }
        }
    }

    /** 释放 VirtualDisplay、ImageReader 并停止 MediaProjection。 */
    fun release() {
        synchronized(lock) {
            if (isStopped) return
            isStopped = true
            releaseDisplayResourcesLocked()
            runCatching { mediaProjection.unregisterCallback(projectionCallback) }
            runCatching { mediaProjection.stop() }
        }
    }

    private fun releaseDisplayResourcesLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun resolveRealDisplayMetrics(): DisplayMetrics {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            metrics.widthPixels = bounds.width()
            metrics.heightPixels = bounds.height()
            metrics.densityDpi = context.resources.displayMetrics.densityDpi
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
        }
        return metrics
    }

    private fun getSystemBarHeight(resourceName: String): Int {
        val resId = context.resources.getIdentifier(resourceName, "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }

    companion object {
        private const val VIRTUAL_DISPLAY_NAME = "DeepSeekScreenTranslatorDisplay"
        private const val MAX_IMAGES = 2
    }
}
