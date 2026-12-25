package com.starpet.floating

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight local runtime and crash logger stored inside app internal filesDir.
 * Automatically trims old entries so log size remains bounded.
 */
object AppLogger {

    private const val LOG_FILE_NAME = "starpet_runtime.log"
    private const val MAX_LOG_BYTES = 128 * 1024
    private const val KEEP_LOG_BYTES = 64 * 1024

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (logFile == null) {
                logFile = File(appCtx.filesDir, LOG_FILE_NAME)
            }
        }
        i(
            "App",
            "Logger initialized (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL})"
        )
    }

    fun i(tag: String, message: String) {
        Log.i("StarPet/$tag", message)
        appendLine("I", tag, message, null)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w("StarPet/$tag", message, throwable)
        appendLine("W", tag, message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("StarPet/$tag", message, throwable)
        appendLine("E", tag, message, throwable)
    }

    fun crash(threadName: String, throwable: Throwable) {
        Log.e("StarPet/CRASH", "Uncaught exception on thread $threadName", throwable)
        appendLine("CRASH", threadName, "Uncaught exception: ${throwable.javaClass.name}: ${throwable.message}", throwable)
    }

    fun readLogs(context: Context? = null): String {
        val file = resolveFile(context) ?: return ""
        synchronized(lock) {
            return try {
                if (!file.exists()) {
                    ""
                } else {
                    file.readText(Charsets.UTF_8)
                }
            } catch (e: Exception) {
                "读取日志失败：${e.localizedMessage ?: e.javaClass.simpleName}"
            }
        }
    }

    fun clearLogs(context: Context? = null) {
        val file = resolveFile(context) ?: return
        synchronized(lock) {
            try {
                if (file.exists()) {
                    file.writeText("", Charsets.UTF_8)
                }
            } catch (_: Exception) {
            }
        }
        i("App", "Logs cleared by user")
    }

    private fun resolveFile(context: Context?): File? {
        logFile?.let { return it }
        if (context != null) {
            synchronized(lock) {
                if (logFile == null) {
                    logFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
                }
            }
        }
        return logFile
    }

    private fun appendLine(level: String, tag: String, message: String, throwable: Throwable?) {
        val file = logFile ?: return
        val timestamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = buildString {
            append("[").append(timestamp).append("] [").append(level).append("/").append(tag).append("] ")
            append(message).append('\n')
            if (throwable != null) {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                append(sw.toString())
                if (!endsWith("\n")) append('\n')
            }
        }

        synchronized(lock) {
            try {
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    trimLogFileLocked(file)
                }
                FileOutputStream(file, true).use { fos ->
                    fos.write(entry.toByteArray(Charsets.UTF_8))
                    fos.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun trimLogFileLocked(file: File) {
        try {
            val bytes = file.readBytes()
            if (bytes.size <= KEEP_LOG_BYTES) return
            var start = bytes.size - KEEP_LOG_BYTES
            while (start < bytes.size && bytes[start] != '\n'.code.toByte()) {
                start++
            }
            if (start < bytes.size - 1) start++ else start = bytes.size - KEEP_LOG_BYTES
            FileOutputStream(file, false).use { fos ->
                fos.write("--- (旧日志已自动裁剪) ---\n".toByteArray(Charsets.UTF_8))
                fos.write(bytes, start, bytes.size - start)
                fos.flush()
            }
        } catch (_: Exception) {
        }
    }
}
