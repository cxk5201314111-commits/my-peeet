package com.starpet.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Movie
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Handles private storage import, OOM-safe sampling, cleanup, white-background removal,
 * and GIF/MP4/image loading for custom pet avatars.
 */
object CustomAvatarHelper {

    private const val TAG = "CustomAvatarHelper"
    private const val DIR_NAME = "custom_pet"
    private const val MAX_IMAGE_IMPORT_SIDE = 720
    private const val MAX_GIF_BYTES = 20L * 1024L * 1024L
    private const val MAX_VIDEO_BYTES = 40L * 1024L * 1024L

    fun getCustomPetDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * Resolves which custom slot to display for a given PetState.
     * Pair.second = true indicates simple/fallback mode where subtle scale micro-animations should run.
     */
    fun resolveSlotForState(
        config: CustomAvatarConfig,
        state: PetState
    ): Pair<CustomAvatarSlot, Boolean>? {
        return when (config.mode) {
            CustomAvatarMode.DEFAULT -> null
            CustomAvatarMode.SINGLE_MEDIA -> {
                val slot = config.singleMedia ?: return null
                if (File(slot.filePath).exists()) slot to true else null
            }
            CustomAvatarMode.PER_STATE -> {
                val exact = config.stateSlots[state]
                if (exact != null && File(exact.filePath).exists()) {
                    exact to false
                } else {
                    val idleFallback = config.stateSlots[PetState.IDLE]
                    if (idleFallback != null && File(idleFallback.filePath).exists()) {
                        idleFallback to true
                    } else {
                        null
                    }
                }
            }
        }
    }

    /**
     * Copies/processes a user-selected Uri into App private storage (`filesDir/custom_pet/`).
     */
    fun importMediaToPrivateDir(
        context: Context,
        uri: Uri,
        slotKey: String,
        allowVideo: Boolean
    ): Result<CustomAvatarSlot> {
        val appCtx = context.applicationContext
        val displayName = queryDisplayName(appCtx, uri)
        val mimeType = appCtx.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
        val detectedType = detectMediaType(appCtx, uri, mimeType, displayName)

        if (detectedType == CustomMediaType.VIDEO && !allowVideo) {
            return Result.failure(
                IllegalArgumentException("一键换图仅支持静态图片或 GIF 动图，MP4 视频请切换到「按状态自定义」")
            )
        }

        val dir = getCustomPetDir(appCtx)
        val stamp = System.currentTimeMillis()
        val safeKey = slotKey.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]"), "_")

        return when (detectedType) {
            CustomMediaType.VIDEO -> {
                val dest = File(dir, "${safeKey}_${stamp}.mp4")
                val copied = copyStreamWithLimit(appCtx, uri, dest, MAX_VIDEO_BYTES)
                if (!copied.isSuccess) {
                    dest.delete()
                    return Result.failure(copied.exceptionOrNull() ?: IllegalStateException("视频拷贝失败"))
                }
                if (!validateVideoReadable(dest)) {
                    dest.delete()
                    return Result.failure(IllegalArgumentException("无法解析该视频文件，请确认是有效的 MP4 视频"))
                }
                AppLogger.i(TAG, "Imported custom video slot=$slotKey path=${dest.name} bytes=${dest.length()}")
                Result.success(
                    CustomAvatarSlot(
                        filePath = dest.absolutePath,
                        mediaType = CustomMediaType.VIDEO,
                        displayName = displayName.ifBlank { dest.name }
                    )
                )
            }

            CustomMediaType.GIF -> {
                val dest = File(dir, "${safeKey}_${stamp}.gif")
                val copied = copyStreamWithLimit(appCtx, uri, dest, MAX_GIF_BYTES)
                if (!copied.isSuccess) {
                    dest.delete()
                    return Result.failure(copied.exceptionOrNull() ?: IllegalStateException("GIF 拷贝失败"))
                }
                AppLogger.i(TAG, "Imported custom GIF slot=$slotKey path=${dest.name} bytes=${dest.length()}")
                Result.success(
                    CustomAvatarSlot(
                        filePath = dest.absolutePath,
                        mediaType = CustomMediaType.GIF,
                        displayName = displayName.ifBlank { dest.name }
                    )
                )
            }

            CustomMediaType.IMAGE -> {
                val dest = File(dir, "${safeKey}_${stamp}.png")
                val saved = importCompressedPng(appCtx, uri, dest, MAX_IMAGE_IMPORT_SIDE)
                if (!saved) {
                    dest.delete()
                    return Result.failure(IllegalArgumentException("图片读取或压缩失败，请换一张 PNG/JPG/WebP 重试"))
                }
                AppLogger.i(TAG, "Imported custom image slot=$slotKey path=${dest.name} bytes=${dest.length()}")
                Result.success(
                    CustomAvatarSlot(
                        filePath = dest.absolutePath,
                        mediaType = CustomMediaType.IMAGE,
                        displayName = displayName.ifBlank { dest.name }
                    )
                )
            }
        }
    }

    fun deleteFileSafely(context: Context, path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val dir = getCustomPetDir(context).canonicalFile
            val target = File(path).canonicalFile
            if (target.path.startsWith(dir.path) && target.exists()) {
                target.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun cleanupUnusedFiles(context: Context, referencedPaths: Set<String>) {
        try {
            val dir = getCustomPetDir(context)
            val normalizedKeep = referencedPaths.mapNotNull {
                try {
                    File(it).canonicalPath
                } catch (_: Exception) {
                    null
                }
            }.toSet()
            dir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    val canon = try {
                        file.canonicalPath
                    } catch (_: Exception) {
                        file.absolutePath
                    }
                    if (canon !in normalizedKeep) {
                        file.delete()
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to cleanup unused custom avatar files", e)
        }
    }

    fun clearAllCustomFiles(context: Context) {
        try {
            val dir = getCustomPetDir(context)
            dir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    file.delete()
                }
            }
            AppLogger.i(TAG, "Cleared all custom avatar files")
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to clear custom avatar directory", e)
        }
    }

    // ==================== Decoding & White-Background Removal ====================

    fun decodeStaticBitmap(
        file: File,
        maxSidePx: Int = 512,
        removeWhiteBg: Boolean = false
    ): Bitmap? {
        if (!file.exists()) return null
        val decoded = ImageUtils.decodeSampledBitmapFromFile(file.absolutePath, maxSidePx) ?: return null
        val scaled = ImageUtils.scaleBitmapMaxSide(decoded, maxSidePx)
        if (scaled !== decoded) {
            decoded.recycle()
        }
        return if (removeWhiteBg) {
            val keyed = removeWhiteBackground(scaled)
            if (keyed !== scaled) {
                scaled.recycle()
            }
            keyed
        } else {
            scaled
        }
    }

    fun decodeGifDrawableNative(file: File, maxSidePx: Int = 512): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !file.exists()) return null
        return try {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > maxSidePx && w > 0 && h > 0) {
                    val ratio = maxSidePx.toFloat() / longest.toFloat()
                    val tw = (w * ratio).roundToInt().coerceAtLeast(1)
                    val th = (h * ratio).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(tw, th)
                }
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "Native GIF decode failed for ${file.name}", e)
            null
        }
    }

    /**
     * Extracts sampled frames from a GIF file and optionally removes connected white background.
     * Used on API 26-27 or when white-background removal is enabled for GIFs.
     */
    @Suppress("DEPRECATION")
    fun extractGifFrames(
        file: File,
        maxSidePx: Int = 320,
        maxFrames: Int = 14,
        removeWhiteBg: Boolean = false
    ): List<Bitmap> {
        if (!file.exists()) return emptyList()
        val frames = mutableListOf<Bitmap>()
        try {
            val movie = FileInputStream(file).use { fis -> Movie.decodeStream(fis) }
            if (movie != null && movie.width() > 0 && movie.height() > 0) {
                val origW = movie.width()
                val origH = movie.height()
                val scale = min(1f, maxSidePx.toFloat() / max(origW, origH).toFloat())
                val tw = (origW * scale).roundToInt().coerceAtLeast(1)
                val th = (origH * scale).roundToInt().coerceAtLeast(1)
                val duration = movie.duration()
                val count = if (duration <= 0) 1 else maxFrames.coerceIn(1, 16)

                for (i in 0 until count) {
                    val timeMs = if (count == 1 || duration <= 0) 0 else (duration * i) / count
                    movie.setTime(timeMs)
                    val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.scale(scale, scale)
                    movie.draw(canvas, 0f, 0f)
                    val finalBmp = if (removeWhiteBg) {
                        removeWhiteBackground(bmp).also { if (it !== bmp) bmp.recycle() }
                    } else {
                        bmp
                    }
                    frames.add(finalBmp)
                }
                return frames
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Movie GIF frame extraction failed for ${file.name}, falling back to static frame", e)
            frames.forEach { if (!it.isRecycled) it.recycle() }
            frames.clear()
        }

        // Fallback: single frame
        decodeStaticBitmap(file, maxSidePx = maxSidePx, removeWhiteBg = removeWhiteBg)?.let {
            frames.add(it)
        }
        return frames
    }

    /**
     * Extracts evenly-spaced frames from a local MP4 video and removes connected white background.
     * Used when user enables "removeWhiteBackground" on an MP4 avatar.
     */
    fun extractVideoFramesWithWhiteKey(
        file: File,
        maxSidePx: Int = 320,
        maxFrames: Int = 14
    ): List<Bitmap> {
        if (!file.exists()) return emptyList()
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(100L) ?: 1500L
            val frameCount = ((durationMs / 160L).toInt()).coerceIn(6, maxFrames)

            for (i in 0 until frameCount) {
                val timeUs = (durationMs * 1000L * i) / frameCount
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue
                val scaled = ImageUtils.scaleBitmapMaxSide(raw, maxSidePx)
                if (scaled !== raw) {
                    raw.recycle()
                }
                val keyed = removeWhiteBackground(scaled)
                if (keyed !== scaled) {
                    scaled.recycle()
                }
                frames.add(keyed)
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "Video white-key frame extraction failed for ${file.name}", e)
            frames.forEach { if (!it.isRecycled) it.recycle() }
            frames.clear()
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
        return frames
    }

    /**
     * Generates a safe preview thumbnail for any custom avatar slot (image, GIF, or MP4).
     */
    fun loadPreviewThumbnail(
        slot: CustomAvatarSlot,
        removeWhiteBg: Boolean,
        maxSidePx: Int = 260
    ): Bitmap? {
        val file = File(slot.filePath)
        if (!file.exists()) return null
        return when (slot.mediaType) {
            CustomMediaType.IMAGE, CustomMediaType.GIF -> {
                decodeStaticBitmap(file, maxSidePx = maxSidePx, removeWhiteBg = removeWhiteBg)
            }
            CustomMediaType.VIDEO -> {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: return null
                    val scaled = ImageUtils.scaleBitmapMaxSide(frame, maxSidePx)
                    if (scaled !== frame) frame.recycle()
                    if (removeWhiteBg) {
                        removeWhiteBackground(scaled).also { if (it !== scaled) scaled.recycle() }
                    } else {
                        scaled
                    }
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Preview thumbnail failed for video ${file.name}", e)
                    null
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /**
     * Removes connected near-white background starting from the 4 edges via BFS flood fill,
     * preserving interior white details (eyes/highlights) and feathering the boundary softly.
     */
    fun removeWhiteBackground(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source

        val argb = source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        val total = w * h
        val pixels = IntArray(total)
        argb.getPixels(pixels, 0, w, 0, 0, w, h)

        val visited = BooleanArray(total)
        val removed = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        fun isSeedOrBgWhite(color: Int): Boolean {
            val a = Color.alpha(color)
            if (a < 24) return true
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            return minC >= 224 && (maxC - minC) <= 34
        }

        fun enqueueIfBg(idx: Int) {
            if (!visited[idx] && isSeedOrBgWhite(pixels[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueueIfBg(x)
            enqueueIfBg((h - 1) * w + x)
        }
        for (y in 1 until h - 1) {
            enqueueIfBg(y * w)
            enqueueIfBg(y * w + (w - 1))
        }

        while (head < tail) {
            val idx = queue[head++]
            removed[idx] = true
            pixels[idx] = 0x00000000

            val x = idx % w
            val y = idx / w
            if (x > 0) enqueueIfBg(idx - 1)
            if (x + 1 < w) enqueueIfBg(idx + 1)
            if (y > 0) enqueueIfBg(idx - w)
            if (y + 1 < h) enqueueIfBg(idx + w)
        }

        // 1px soft feather pass on light fringe pixels bordering removed background
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val idx = rowOffset + x
                if (removed[idx]) continue
                val touchesBg = (x > 0 && removed[idx - 1]) ||
                    (x + 1 < w && removed[idx + 1]) ||
                    (y > 0 && removed[idx - w]) ||
                    (y + 1 < h && removed[idx + w])
                if (!touchesBg) continue

                val c = pixels[idx]
                val a = Color.alpha(c)
                if (a <= 0) continue
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val avg = (r + g + b) / 3
                if (avg >= 200 && (maxC - minC) <= 46) {
                    val factor = ((250 - avg).coerceIn(0, 50) / 50f)
                    val newAlpha = (a * factor * 0.7f).roundToInt().coerceIn(0, a)
                    pixels[idx] = Color.argb(newAlpha, r, g, b)
                }
            }
        }

        argb.setPixels(pixels, 0, w, 0, 0, w, h)
        return argb
    }

    // ==================== Private Import Helpers ====================

    private fun detectMediaType(
        context: Context,
        uri: Uri,
        mimeType: String,
        displayName: String
    ): CustomMediaType {
        val lowerName = displayName.lowercase(Locale.ROOT)
        if (mimeType.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".m4v")) {
            return CustomMediaType.VIDEO
        }
        if (mimeType.contains("gif") || lowerName.endsWith(".gif")) {
            return CustomMediaType.GIF
        }

        // Inspect header bytes as fallback when MIME/extension is generic
        try {
            val header = ByteArray(12)
            val read = context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: 0
            if (read >= 6) {
                val sig = String(header, 0, 6, Charsets.US_ASCII)
                if (sig == "GIF87a" || sig == "GIF89a") {
                    return CustomMediaType.GIF
                }
            }
            if (read >= 8) {
                val box = String(header, 4, 4, Charsets.US_ASCII)
                if (box == "ftyp") {
                    return CustomMediaType.VIDEO
                }
            }
        } catch (_: Exception) {
        }

        return CustomMediaType.IMAGE
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx).orEmpty() else ""
                } else ""
            }.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun copyStreamWithLimit(
        context: Context,
        uri: Uri,
        dest: File,
        maxBytes: Long
    ): Result<Unit> {
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(IllegalStateException("无法打开所选文件"))
            input.use { ins ->
                FileOutputStream(dest).use { fos ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            val mb = maxBytes / (1024 * 1024)
                            return Result.failure(IllegalArgumentException("文件超过 ${mb}MB 上限，请选用更轻量的素材"))
                        }
                        fos.write(buffer, 0, n)
                    }
                    fos.flush()
                }
            }
            if (dest.length() <= 0L) {
                Result.failure(IllegalStateException("所选文件为空"))
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "Stream copy failed for uri=$uri", e)
            Result.failure(e)
        }
    }

    private fun validateVideoReadable(file: File): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            w > 0 && h > 0
        } catch (e: Exception) {
            AppLogger.w(TAG, "Video validation failed for ${file.name}", e)
            false
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun importCompressedPng(
        context: Context,
        uri: Uri,
        dest: File,
        maxSidePx: Int
    ): Boolean {
        return try {
            val orientation = try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return false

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
            } ?: return false

            val rotated = applyExifOrientation(decoded, orientation)
            if (rotated !== decoded) {
                decoded.recycle()
            }

            val scaled = ImageUtils.scaleBitmapMaxSide(rotated, maxSidePx)
            if (scaled !== rotated) {
                rotated.recycle()
            }

            val ok = try {
                FileOutputStream(dest).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                }
                dest.exists() && dest.length() > 0L
            } finally {
                if (!scaled.isRecycled) {
                    scaled.recycle()
                }
            }
            ok
        } catch (e: Exception) {
            AppLogger.e(TAG, "importCompressedPng failed for uri=$uri", e)
            false
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
