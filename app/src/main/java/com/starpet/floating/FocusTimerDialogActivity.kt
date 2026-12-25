package com.starpet.floating

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.starpet.floating.databinding.ActivityFocusTimerDialogBinding
import kotlinx.coroutines.launch
import java.util.Locale

class FocusTimerDialogActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFocusTimerDialogBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFocusTimerDialogBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.focusOverlayRoot.setOnClickListener { finish() }
        binding.focusDialogCard.setOnClickListener { /* consume click */ }
        binding.btnCloseFocusDialog.setOnClickListener { finish() }

        binding.btnPreset15.setOnClickListener { startFocusMinutes(15) }
        binding.btnPreset25.setOnClickListener { startFocusMinutes(25) }
        binding.btnPreset45.setOnClickListener { startFocusMinutes(45) }

        binding.btnStartCustomFocus.setOnClickListener {
            val raw = binding.etCustomMinutes.text?.toString().orEmpty().trim()
            val mins = raw.toIntOrNull()
            if (mins == null || mins !in 1..180) {
                Toast.makeText(this, "请输入 1 ~ 180 之间的整数分钟数", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startFocusMinutes(mins)
        }

        binding.btnStopFocus.setOnClickListener {
            val stopIntent = Intent(this, PetService::class.java).apply {
                action = PetService.ACTION_STOP_FOCUS_TIMER
            }
            startService(stopIntent)
            Toast.makeText(this, "已终止专注倒计时", Toast.LENGTH_SHORT).show()
            finish()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PetStateManager.focusTimerRemainingSec.collect { remaining ->
                    if (remaining > 0) {
                        binding.layoutFocusRunning.visibility = View.VISIBLE
                        val m = remaining / 60
                        val s = remaining % 60
                        binding.tvFocusCountdown.text = String.format(Locale.US, "%02d:%02d", m, s)
                    } else {
                        binding.layoutFocusRunning.visibility = View.GONE
                    }
                }
            }
        }
    }

    private fun startFocusMinutes(minutes: Int) {
        if (!PetStateManager.isPetRunning.value && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启悬浮窗权限并召唤星宠后再使用专注倒计时", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val intent = Intent(this, PetService::class.java).apply {
            action = PetService.ACTION_START_FOCUS_TIMER
            putExtra(PetService.EXTRA_FOCUS_MINUTES, minutes)
        }
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "已开始 $minutes 分钟专注倒计时 ⏱", Toast.LENGTH_SHORT).show()
        finish()
    }
}
