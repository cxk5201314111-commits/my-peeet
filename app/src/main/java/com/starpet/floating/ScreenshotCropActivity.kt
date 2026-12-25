package com.starpet.floating

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.starpet.floating.databinding.ActivityScreenshotCropBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class ScreenshotCropActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IMAGE_PATH = "extra_screenshot_image_path"
    }

    private lateinit var binding: ActivityScreenshotCropBinding
    private var sourceBitmap: Bitmap? = null
    private var isProcessing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScreenshotCropBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val imagePath = intent.getStringExtra(EXTRA_IMAGE_PATH)
        if (imagePath.isNullOrBlank()) {
            Toast.makeText(this, "未找到截屏图片路径", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val bitmap = ImageUtils.decodeSampledBitmapFromFile(imagePath, maxSidePx = 2200)
        if (bitmap == null) {
            Toast.makeText(this, "截屏图片加载失败，请重试", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sourceBitmap = bitmap
        binding.ivScreenshot.setImageBitmap(bitmap)

        binding.ivScreenshot.post {
            updateOverlayImageBounds()
        }
        binding.ivScreenshot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateOverlayImageBounds()
        }

        binding.btnCropCancel.setOnClickListener {
            finish()
        }

        binding.btnSendCrop.setOnClickListener {
            exportAndLaunchChat(cropSelection = true)
        }

        binding.btnSendFullScreen.setOnClickListener {
            exportAndLaunchChat(cropSelection = false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.ivScreenshot.setImageDrawable(null)
        sourceBitmap?.recycle()
        sourceBitmap = null
    }

    private fun updateOverlayImageBounds() {
        val drawable = binding.ivScreenshot.drawable ?: return
        val rect = RectF(
            0f,
            0f,
            drawable.intrinsicWidth.toFloat(),
            drawable.intrinsicHeight.toFloat()
        )
        binding.ivScreenshot.imageMatrix.mapRect(rect)
        rect.offset(
            binding.ivScreenshot.paddingLeft.toFloat(),
            binding.ivScreenshot.paddingTop.toFloat()
        )
        binding.cropOverlay.setImageBounds(rect)
    }

    private fun exportAndLaunchChat(cropSelection: Boolean) {
        val src = sourceBitmap ?: return
        if (isProcessing) return
        isProcessing = true
        binding.btnSendCrop.isEnabled = false
        binding.btnSendFullScreen.isEnabled = false

        val normRect = if (cropSelection) binding.cropOverlay.getNormalizedCropRect() else RectF(0f, 0f, 1f, 1f)

        lifecycleScope.launch {
            val outPath = withContext(Dispatchers.IO) {
                try {
                    val left = (normRect.left * src.width).roundToInt().coerceIn(0, src.width - 1)
                    val top = (normRect.top * src.height).roundToInt().coerceIn(0, src.height - 1)
                    val right = (normRect.right * src.width).roundToInt().coerceIn(left + 1, src.width)
                    val bottom = (normRect.bottom * src.height).roundToInt().coerceIn(top + 1, src.height)
                    val cropW = (right - left).coerceAtLeast(1)
                    val cropH = (bottom - top).coerceAtLeast(1)

                    val cropped = if (cropSelection) {
                        Bitmap.createBitmap(src, left, top, cropW, cropH)
                    } else {
                        src
                    }
                    val scaled = ImageUtils.scaleBitmapMaxSide(cropped, maxSidePx = 1280)
                    val outFile = ImageUtils.createAiImageCacheFile(
                        cacheDir,
                        if (cropSelection) "crop" else "full"
                    )
                    val ok = ImageUtils.saveCompressedJpeg(scaled, outFile, quality = 80)

                    if (scaled !== cropped) {
                        scaled.recycle()
                    }
                    if (cropped !== src) {
                        cropped.recycle()
                    }
                    if (ok) outFile.absolutePath else null
                } catch (_: Exception) {
                    null
                }
            }

            if (outPath == null) {
                isProcessing = false
                binding.btnSendCrop.isEnabled = true
                binding.btnSendFullScreen.isEnabled = true
                Toast.makeText(this@ScreenshotCropActivity, "图片裁剪压缩失败，请重试", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val solvePrompt = PetRepository.loadAppearanceConfig(this@ScreenshotCropActivity).solvePrompt
            val chatIntent = Intent(this@ScreenshotCropActivity, AiChatPopupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(AiChatPopupActivity.EXTRA_IMAGE_PATH, outPath)
                putExtra(AiChatPopupActivity.EXTRA_AUTO_PROMPT, solvePrompt)
                putExtra(AiChatPopupActivity.EXTRA_AUTO_SEND, true)
            }
            startActivity(chatIntent)
            finish()
        }
    }
}
