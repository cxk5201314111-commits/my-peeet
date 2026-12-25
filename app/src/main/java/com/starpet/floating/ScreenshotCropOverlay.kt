package com.starpet.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Full-screen WindowManager floating crop overlay so region selection works reliably
 * without triggering background Activity launch restrictions on Chinese OEM ROMs.
 */
class ScreenshotCropOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val scope: CoroutineScope
) {

    companion object {
        private const val TAG = "ScreenshotCropOverlay"
    }

    private var rootView: OverlayRootFrameLayout? = null
    private var ivScreenshot: ImageView? = null
    private var cropOverlay: CropOverlayView? = null
    private var tvCropHint: TextView? = null
    private var tvCropLoading: TextView? = null
    private var btnCancel: TextView? = null
    private var btnReset: TextView? = null
    private var btnConfirm: TextView? = null

    private var sourceBitmap: Bitmap? = null
    private var loadJob: Job? = null
    private var cropJob: Job? = null
    private var isProcessing = false
    private var isShowing = false

    fun isVisible(): Boolean = isShowing

    @SuppressLint("InflateParams")
    fun show(
        screenshotUri: Uri,
        onConfirmed: (croppedFilePath: String) -> Unit,
        onDismissed: () -> Unit
    ) {
        dismissInternal(invokeCallback = false)

        val themedContext = ContextThemeWrapper(context, R.style.Theme_StarPet_FullScreenDark)
        val view = LayoutInflater.from(themedContext)
            .inflate(R.layout.layout_screenshot_crop_overlay, null) as OverlayRootFrameLayout

        rootView = view
        ivScreenshot = view.findViewById(R.id.ivOverlayScreenshot)
        cropOverlay = view.findViewById(R.id.overlayCropView)
        tvCropHint = view.findViewById(R.id.tvOverlayCropHint)
        tvCropLoading = view.findViewById(R.id.tvOverlayLoading)
        btnCancel = view.findViewById(R.id.btnOverlayCropCancel)
        btnReset = view.findViewById(R.id.btnOverlayCropReset)
        btnConfirm = view.findViewById(R.id.btnOverlayCropConfirm)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        view.isFocusableInTouchMode = true
        view.onBackPressedListener = {
            if (!isProcessing) {
                AppLogger.i(TAG, "Crop overlay dismissed via Back key")
                dismissInternal(invokeCallback = true, onDismissed = onDismissed)
            }
        }

        btnCancel?.setOnClickListener {
            if (!isProcessing) {
                AppLogger.i(TAG, "Crop overlay cancelled by user")
                dismissInternal(invokeCallback = true, onDismissed = onDismissed)
            }
        }

        btnReset?.setOnClickListener {
            if (!isProcessing) {
                cropOverlay?.clearSelection()
                tvCropHint?.text = "请在屏幕上拖动手指框选题目区域"
                AppLogger.i(TAG, "Crop selection cleared for re-selection")
            }
        }

        btnConfirm?.setOnClickListener {
            confirmAndCrop(onConfirmed = onConfirmed, onDismissed = onDismissed)
        }

        ivScreenshot?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateOverlayImageBounds()
        }

        try {
            windowManager.addView(view, params)
            view.requestFocus()
            isShowing = true
            AppLogger.i(TAG, "Crop overlay shown for uri=$screenshotUri")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to add crop overlay window", e)
            Toast.makeText(context, "无法打开框选悬浮窗，请确认悬浮窗权限已开启", Toast.LENGTH_LONG).show()
            dismissInternal(invokeCallback = true, onDismissed = onDismissed)
            return
        }

        setActionButtonsEnabled(enabled = false, allowCancel = true)
        tvCropLoading?.visibility = View.VISIBLE

        loadJob = scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                ImageUtils.decodeSampledBitmapFromUri(context, screenshotUri, maxSidePx = 2200)
            }
            if (!isShowing || rootView !== view) {
                decoded?.recycle()
                return@launch
            }
            if (decoded == null) {
                AppLogger.e(TAG, "Failed to decode screenshot bitmap from uri=$screenshotUri")
                Toast.makeText(context, "截屏图片读取失败，请确认已授予「全部照片」读取权限", Toast.LENGTH_LONG).show()
                dismissInternal(invokeCallback = true, onDismissed = onDismissed)
                return@launch
            }
            sourceBitmap = decoded
            tvCropLoading?.visibility = View.GONE
            ivScreenshot?.setImageBitmap(decoded)
            ivScreenshot?.post {
                updateOverlayImageBounds()
            }
            setActionButtonsEnabled(enabled = true, allowCancel = true)
        }
    }

    fun dismiss() {
        dismissInternal(invokeCallback = false)
    }

    private fun updateOverlayImageBounds() {
        val imageView = ivScreenshot ?: return
        val drawable = imageView.drawable ?: return
        val rect = RectF(
            0f,
            0f,
            drawable.intrinsicWidth.toFloat(),
            drawable.intrinsicHeight.toFloat()
        )
        imageView.imageMatrix.mapRect(rect)
        rect.offset(
            imageView.paddingLeft.toFloat(),
            imageView.paddingTop.toFloat()
        )
        cropOverlay?.setImageBounds(rect)
    }

    private fun confirmAndCrop(
        onConfirmed: (croppedFilePath: String) -> Unit,
        onDismissed: () -> Unit
    ) {
        if (isProcessing) return
        val src = sourceBitmap ?: return
        val overlay = cropOverlay ?: return
        if (!overlay.hasValidSelection()) {
            Toast.makeText(context, "请先用手指拖动框选要搜题的区域", Toast.LENGTH_SHORT).show()
            return
        }

        isProcessing = true
        setActionButtonsEnabled(enabled = false, allowCancel = false)
        btnConfirm?.text = "处理中..."

        val normRect = overlay.getNormalizedCropRect()
        // Detach bitmap ownership from UI before recycling after IO crop finishes
        val bitmapToCrop = src
        sourceBitmap = null
        ivScreenshot?.setImageDrawable(null)

        cropJob = scope.launch {
            val outPath = withContext(Dispatchers.IO) {
                try {
                    val left = (normRect.left * bitmapToCrop.width).roundToInt().coerceIn(0, bitmapToCrop.width - 1)
                    val top = (normRect.top * bitmapToCrop.height).roundToInt().coerceIn(0, bitmapToCrop.height - 1)
                    val right = (normRect.right * bitmapToCrop.width).roundToInt().coerceIn(left + 1, bitmapToCrop.width)
                    val bottom = (normRect.bottom * bitmapToCrop.height).roundToInt().coerceIn(top + 1, bitmapToCrop.height)
                    val cropW = (right - left).coerceAtLeast(1)
                    val cropH = (bottom - top).coerceAtLeast(1)

                    val cropped = Bitmap.createBitmap(bitmapToCrop, left, top, cropW, cropH)
                    val scaled = ImageUtils.scaleBitmapMaxSide(cropped, maxSidePx = 1280)
                    val outFile = ImageUtils.createAiImageCacheFile(context.cacheDir, "crop")
                    val ok = ImageUtils.saveCompressedJpeg(scaled, outFile, quality = 82)

                    if (scaled !== cropped) {
                        scaled.recycle()
                    }
                    if (cropped !== bitmapToCrop) {
                        cropped.recycle()
                    }
                    if (ok) outFile.absolutePath else null
                } catch (e: Exception) {
                    AppLogger.e(TAG, "Crop/compress bitmap failed", e)
                    null
                } finally {
                    if (!bitmapToCrop.isRecycled) {
                        bitmapToCrop.recycle()
                    }
                }
            }

            isProcessing = false
            removeOverlayViewOnly()

            if (outPath != null) {
                AppLogger.i(TAG, "Crop confirmed and saved to $outPath")
                onConfirmed(outPath)
            } else {
                Toast.makeText(context, "图片裁剪压缩失败，请重试", Toast.LENGTH_LONG).show()
                onDismissed()
            }
        }
    }

    private fun setActionButtonsEnabled(enabled: Boolean, allowCancel: Boolean) {
        btnCancel?.isEnabled = allowCancel
        btnCancel?.alpha = if (allowCancel) 1f else 0.55f
        btnReset?.isEnabled = enabled
        btnConfirm?.isEnabled = enabled
        val alpha = if (enabled) 1f else 0.55f
        btnReset?.alpha = alpha
        btnConfirm?.alpha = alpha
    }

    private fun dismissInternal(invokeCallback: Boolean, onDismissed: (() -> Unit)? = null) {
        loadJob?.cancel()
        loadJob = null
        // Do not cancel an in-flight cropJob that owns bitmapToCrop; it recycles in finally
        removeOverlayViewOnly()
        sourceBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
        sourceBitmap = null
        isProcessing = false
        if (invokeCallback) {
            onDismissed?.invoke()
        }
    }

    private fun removeOverlayViewOnly() {
        isShowing = false
        ivScreenshot?.setImageDrawable(null)
        rootView?.let { view ->
            try {
                if (view.isAttachedToWindow) {
                    windowManager.removeView(view)
                }
            } catch (_: Exception) {
            }
        }
        rootView = null
        ivScreenshot = null
        cropOverlay = null
        tvCropHint = null
        tvCropLoading = null
        btnCancel = null
        btnReset = null
        btnConfirm = null
    }
}
