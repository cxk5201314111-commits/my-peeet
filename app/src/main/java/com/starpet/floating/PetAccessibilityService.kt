package com.starpet.floating

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.util.concurrent.Executors

/**
 * Lightweight screenshot-only AccessibilityService (Android 11+).
 * Does NOT request window content retrieval.
 */
class PetAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PetAccessibilityService? = null
            private set

        private val ioExecutor = Executors.newSingleThreadExecutor()
        private val mainHandler = Handler(Looper.getMainLooper())

        fun isServiceEnabled(context: Context): Boolean {
            if (instance != null) return true
            return try {
                val expected = ComponentName(context, PetAccessibilityService::class.java)
                    .flattenToString()
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                enabled.split(':').any { it.equals(expected, ignoreCase = true) }
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: this service is strictly for on-demand screenshot capture.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun captureScreenToFile(
        outFile: File,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onComplete(false, "当前系统低于 Android 11，不支持无障碍截屏，请使用 AI 对话窗内的「相册选图」")
            return
        }

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val softBitmap: Bitmap? = try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            try {
                                hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hwBitmap?.recycle()
                            }
                        } catch (_: Exception) {
                            null
                        } finally {
                            try {
                                hardwareBuffer.close()
                            } catch (_: Exception) {
                            }
                        }

                        if (softBitmap == null) {
                            onComplete(false, "截屏图像转换失败，请重试")
                            return
                        }

                        ioExecutor.execute {
                            val saved = try {
                                ImageUtils.saveCompressedJpeg(softBitmap, outFile, quality = 88)
                            } finally {
                                softBitmap.recycle()
                            }
                            mainHandler.post {
                                if (saved) {
                                    onComplete(true, null)
                                } else {
                                    onComplete(false, "截屏缓存写入失败，请检查存储空间")
                                }
                            }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val msg = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                                "截屏间隔太短啦，请稍等 1 秒后再试"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                                "无障碍截屏权限未生效，请到系统无障碍中重新开关一次"
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
                                "当前页面不支持截屏（可能为隐私受保护界面），可改用「相册选图」"
                            ERROR_TAKE_SCREENSHOT_INVALID_WINDOW ->
                                "当前窗口暂无法截屏，请切回题目页面后再试"
                            else ->
                                "截屏失败（错误码 $errorCode），请稍后再试或使用「相册选图」"
                        }
                        onComplete(false, msg)
                    }
                }
            )
        } catch (e: Exception) {
            onComplete(false, "截屏触发异常：${e.localizedMessage ?: "未知错误"}")
        }
    }
}
