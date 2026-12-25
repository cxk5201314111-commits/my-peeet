package com.starpet.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageUtils {

    private const val CACHE_IMAGE_PREFIX = "ai_img_"

    fun scaleBitmapMaxSide(source: Bitmap, maxSidePx: Int = 1280): Bitmap {
        val w = source.width
        val h = source.height
        val longest = max(w, h)
        if (longest <= maxSidePx || w <= 0 || h <= 0) {
            return source
        }
        val ratio = maxSidePx.toFloat() / longest.toFloat()
        val targetW = (w * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    fun saveCompressedJpeg(bitmap: Bitmap, outFile: File, quality: Int = 80): Boolean {
        return try {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 95), fos)
                fos.flush()
            }
            outFile.exists() && outFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    fun createAiImageCacheFile(cacheDir: File, tag: String = "img"): File {
        cleanupOldCacheImages(cacheDir)
        return File(cacheDir, "${CACHE_IMAGE_PREFIX}${tag}_${System.currentTimeMillis()}.jpg")
    }

    fun copyUriToCompressedCacheJpeg(
        context: Context,
        uri: Uri,
        maxSidePx: Int = 1280,
        quality: Int = 80
    ): File? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while ((origW / sampleSize) > maxSidePx * 2 || (origH / sampleSize) > maxSidePx * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val scaled = scaleBitmapMaxSide(decoded, maxSidePx)
            val outFile = createAiImageCacheFile(context.cacheDir, "pick")
            val ok = saveCompressedJpeg(scaled, outFile, quality)
            if (scaled !== decoded) {
                scaled.recycle()
            }
            decoded.recycle()
            if (ok) outFile else null
        } catch (_: Exception) {
            null
        }
    }

    fun decodeSampledBitmapFromUri(context: Context, uri: Uri, maxSidePx: Int = 2400): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while ((origW / sampleSize) > maxSidePx * 2 || (origH / sampleSize) > maxSidePx * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun decodeSampledBitmapFromFile(filePath: String, maxSidePx: Int = 2048): Bitmap? {
        return try {
            val file = File(filePath)
            if (!file.exists()) return null
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, boundsOpts)
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while ((origW / sampleSize) > maxSidePx * 2 || (origH / sampleSize) > maxSidePx * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(filePath, decodeOpts)
        } catch (_: Exception) {
            null
        }
    }

    fun encodeFileToBase64DataUrl(filePath: String): String? {
        return try {
            val file = File(filePath)
            if (!file.exists() || file.length() <= 0L) return null
            val bytes = file.readBytes()
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:image/jpeg;base64,$encoded"
        } catch (_: Exception) {
            null
        }
    }

    fun cleanupOldCacheImages(cacheDir: File, keepCount: Int = 12) {
        try {
            val files = cacheDir.listFiles { file ->
                file.isFile && file.name.startsWith(CACHE_IMAGE_PREFIX)
            } ?: return
            if (files.size <= keepCount) return
            files.sortedByDescending { it.lastModified() }
                .drop(keepCount)
                .forEach { it.delete() }
        } catch (_: Exception) {
        }
    }
}
