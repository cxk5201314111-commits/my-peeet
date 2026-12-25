package com.starpet.floating

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Minimal invisible foreground relay activity required on Android 10+ to gain window focus
 * before reading system clipboard text, then immediately forwards it to AiChatPopupActivity.
 */
class ClipboardRelayActivity : AppCompatActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var handled = false

    private val safetyTimeoutRunnable = Runnable {
        if (!handled) {
            handled = true
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainHandler.postDelayed(safetyTimeoutRunnable, 1500L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled) {
            handled = true
            mainHandler.removeCallbacks(safetyTimeoutRunnable)
            mainHandler.post {
                readClipboardAndForward()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(safetyTimeoutRunnable)
    }

    private fun readClipboardAndForward() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = try {
            cm?.primaryClip
        } catch (_: Exception) {
            null
        }
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        } else {
            ""
        }

        if (text.isBlank()) {
            Toast.makeText(this, "剪贴板里还没有文字内容哦", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val prompt = PetRepository.loadAppearanceConfig(this).clipboardPrompt
        val combined = "$prompt\n\n$text"
        val intent = Intent(this, AiChatPopupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(AiChatPopupActivity.EXTRA_AUTO_PROMPT, combined)
            putExtra(AiChatPopupActivity.EXTRA_AUTO_SEND, true)
        }
        startActivity(intent)
        finish()
    }
}
