package com.starpet.floating

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class DetectedScreenshot(
    val mediaId: Long,
    val contentUri: Uri,
    val displayName: String,
    val relativePath: String,
    val dateAddedSec: Long
)

/**
 * Monitors MediaStore.Images.Media.EXTERNAL_CONTENT_URI for newly created system screenshots.
 * Includes write-delay handling (IS_PENDING / size check), keyword filtering, 5s freshness check,
 * and URI/ID deduplication.
 */
class ScreenshotMonitor(
    private val context: Context,
    private val onScreenshotDetected: (DetectedScreenshot) -> Unit
) {

    companion object {
        private const val TAG = "ScreenshotMonitor"
        private const val INITIAL_DELAY_MS = 400L
        private const val RETRY_DELAY_MS = 450L
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val MAX_FRESH_AGE_SEC = 5L
        private const val DUPLICATE_NAME_WINDOW_MS = 6000L
        private const val MAX_TRACKED_IDS = 80

        private val SCREENSHOT_KEYWORDS = listOf(
            "screenshot",
            "screen_shot",
            "screen-shot",
            "screencap",
            "screen_cap",
            "screen-cap",
            "screencapture",
            "screen_capture",
            "截屏",
            "截图"
        )

        private val EXCLUDED_KEYWORDS = listOf(
            "thumbnail",
            ".pending",
            "ai_img_",
            "starpet"
        )
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var isRegistered = false
    private var pendingCheckJob: Job? = null

    private val handledIds = LinkedHashMap<Long, Long>()
    private val handledNames = LinkedHashMap<String, Long>()

    private val contentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            if (!isRegistered) return
            scheduleInspect(triggerUri = uri, triggerTimeSec = System.currentTimeMillis() / 1000L)
        }
    }

    fun start() {
        if (isRegistered) return
        try {
            appContext.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                contentObserver
            )
            isRegistered = true
            val permState = PermissionHelper.getMediaPermissionState(appContext)
            AppLogger.i(TAG, "Screenshot monitor registered (mediaPermission=$permState)")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to register screenshot ContentObserver", e)
        }
    }

    fun stop() {
        pendingCheckJob?.cancel()
        pendingCheckJob = null
        if (!isRegistered) return
        try {
            appContext.contentResolver.unregisterContentObserver(contentObserver)
            AppLogger.i(TAG, "Screenshot monitor unregistered")
        } catch (e: Exception) {
            AppLogger.w(TAG, "Error unregistering ContentObserver", e)
        } finally {
            isRegistered = false
        }
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    /**
     * Queries the most recent screenshot from MediaStore (for manual "solve latest screenshot" trigger).
     */
    suspend fun queryLatestScreenshot(): DetectedScreenshot? = withContext(Dispatchers.IO) {
        if (!PermissionHelper.hasAnyMediaPermission(appContext)) {
            return@withContext null
        }
        val result = queryRecentCandidate(triggerTimeSec = null, requireFresh = false)
        result.candidate
    }

    private fun scheduleInspect(triggerUri: Uri?, triggerTimeSec: Long) {
        if (!PermissionHelper.hasAnyMediaPermission(appContext)) {
            AppLogger.w(TAG, "MediaStore changed ($triggerUri), skipped: missing photo read permission")
            return
        }

        // Coalesce burst onChange callbacks from the same screenshot write
        pendingCheckJob?.cancel()
        pendingCheckJob = scope.launch {
            delay(INITIAL_DELAY_MS)
            for (attempt in 1..MAX_RETRY_ATTEMPTS) {
                val scan = queryRecentCandidate(triggerTimeSec = triggerTimeSec, requireFresh = true)
                val candidate = scan.candidate
                if (candidate != null) {
                    if (isReadableImage(candidate.contentUri)) {
                        if (markHandledIfNew(candidate)) {
                            AppLogger.i(
                                TAG,
                                "Matched screenshot: id=${candidate.mediaId}, name=${candidate.displayName}, path=${candidate.relativePath}, attempt=$attempt"
                            )
                            withContext(Dispatchers.Main) {
                                if (isRegistered) {
                                    onScreenshotDetected(candidate)
                                }
                            }
                        }
                        return@launch
                    } else if (attempt < MAX_RETRY_ATTEMPTS) {
                        AppLogger.i(
                            TAG,
                            "Screenshot uri not yet readable (id=${candidate.mediaId}, attempt=$attempt), retrying..."
                        )
                        delay(RETRY_DELAY_MS)
                        continue
                    } else {
                        AppLogger.w(TAG, "Screenshot uri unreadable after $attempt attempts: ${candidate.contentUri}")
                        return@launch
                    }
                }

                if (scan.sawPending && attempt < MAX_RETRY_ATTEMPTS) {
                    AppLogger.i(TAG, "Detected pending/empty screenshot row (attempt=$attempt), waiting...")
                    delay(RETRY_DELAY_MS)
                } else {
                    return@launch
                }
            }
        }
    }

    private data class ScanResult(
        val candidate: DetectedScreenshot? = null,
        val sawPending: Boolean = false
    )

    private fun queryRecentCandidate(triggerTimeSec: Long?, requireFresh: Boolean): ScanResult {
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
                add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        var sawPending = false

        try {
            appContext.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else -1
                val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else -1
                val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                } else -1
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                } else -1

                val nowSec = System.currentTimeMillis() / 1000L
                val maxInspectRows = if (requireFresh) 6 else 25
                var inspected = 0

                while (cursor.moveToNext() && inspected < maxInspectRows) {
                    inspected++
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    val dateAdded = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val relativePath = if (relPathCol >= 0) cursor.getString(relPathCol).orEmpty() else ""
                    val bucketName = if (bucketCol >= 0) cursor.getString(bucketCol).orEmpty() else ""
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val isPending = if (pendingCol >= 0) cursor.getInt(pendingCol) else 0

                    if (requireFresh && triggerTimeSec != null) {
                        val ageAtTrigger = triggerTimeSec - dateAdded
                        val ageNow = nowSec - dateAdded
                        // Must be added within recent 5 seconds (allow minor -2s clock skew)
                        if (dateAdded <= 0L || ageAtTrigger < -2L || ageAtTrigger > MAX_FRESH_AGE_SEC || ageNow > MAX_FRESH_AGE_SEC + 4L) {
                            continue
                        }
                    }

                    if (!isScreenshotMatch(relativePath, displayName, bucketName, dataPath)) {
                        continue
                    }

                    if (isPending != 0 || size <= 0L) {
                        sawPending = true
                        continue
                    }

                    if (requireFresh && isAlreadyHandled(id, displayName)) {
                        continue
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    val effectivePath = relativePath.ifBlank { dataPath }.ifBlank { bucketName }
                    return ScanResult(
                        candidate = DetectedScreenshot(
                            mediaId = id,
                            contentUri = contentUri,
                            displayName = displayName,
                            relativePath = effectivePath,
                            dateAddedSec = dateAdded
                        ),
                        sawPending = sawPending
                    )
                }
            }
        } catch (se: SecurityException) {
            AppLogger.e(TAG, "MediaStore query denied by SecurityException", se)
        } catch (e: Exception) {
            AppLogger.e(TAG, "MediaStore query error", e)
        }

        return ScanResult(candidate = null, sawPending = sawPending)
    }

    private fun isScreenshotMatch(
        relativePath: String,
        displayName: String,
        bucketName: String,
        dataPath: String
    ): Boolean {
        val combined = "$relativePath/$bucketName/$displayName/$dataPath".lowercase(Locale.ROOT)
        if (EXCLUDED_KEYWORDS.any { combined.contains(it) }) {
            return false
        }
        return SCREENSHOT_KEYWORDS.any { combined.contains(it) }
    }

    private fun isReadableImage(uri: Uri): Boolean {
        return try {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(16)
                stream.read(buf) > 0
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun isAlreadyHandled(id: Long, displayName: String): Boolean {
        if (handledIds.containsKey(id)) return true
        val normName = displayName.trim().lowercase(Locale.ROOT)
        if (normName.isNotEmpty()) {
            val prevTs = handledNames[normName]
            if (prevTs != null && System.currentTimeMillis() - prevTs < DUPLICATE_NAME_WINDOW_MS) {
                return true
            }
        }
        return false
    }

    @Synchronized
    private fun markHandledIfNew(candidate: DetectedScreenshot): Boolean {
        if (isAlreadyHandled(candidate.mediaId, candidate.displayName)) return false
        val now = System.currentTimeMillis()
        handledIds[candidate.mediaId] = now
        val normName = candidate.displayName.trim().lowercase(Locale.ROOT)
        if (normName.isNotEmpty()) {
            handledNames[normName] = now
        }
        while (handledIds.size > MAX_TRACKED_IDS) {
            val firstKey = handledIds.keys.firstOrNull() ?: break
            handledIds.remove(firstKey)
        }
        while (handledNames.size > MAX_TRACKED_IDS) {
            val firstKey = handledNames.keys.firstOrNull() ?: break
            handledNames.remove(firstKey)
        }
        return true
    }
}
