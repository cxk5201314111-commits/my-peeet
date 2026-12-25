package com.starpet.floating

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.starpet.floating.databinding.ActivityGestureSettingsBinding

class GestureSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGestureSettingsBinding
    private val actions = GestureAction.entries

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGestureSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnGestureBack.setOnClickListener { finish() }

        val labels = actions.map { it.label }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        binding.spinnerSingleTap.adapter = adapter
        binding.spinnerDoubleTap.adapter = adapter
        binding.spinnerTripleTap.adapter = adapter
        binding.spinnerLongPress.adapter = adapter

        applyConfigToSpinners(PetRepository.loadGestureConfig(this))

        binding.btnResetGestures.setOnClickListener {
            val defaults = PetRepository.resetGestureConfig(this)
            applyConfigToSpinners(defaults)
            Toast.makeText(this, "已恢复默认推荐手势绑定", Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveGestures.setOnClickListener {
            val config = GestureConfig(
                singleTap = selectedAction(binding.spinnerSingleTap),
                doubleTap = selectedAction(binding.spinnerDoubleTap),
                tripleTap = selectedAction(binding.spinnerTripleTap),
                longPress = selectedAction(binding.spinnerLongPress)
            )
            PetRepository.saveGestureConfig(this, config)
            Toast.makeText(this, "手势映射已保存并立即生效 ✨", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun applyConfigToSpinners(config: GestureConfig) {
        binding.spinnerSingleTap.setSelection(actions.indexOf(config.singleTap).coerceAtLeast(0))
        binding.spinnerDoubleTap.setSelection(actions.indexOf(config.doubleTap).coerceAtLeast(0))
        binding.spinnerTripleTap.setSelection(actions.indexOf(config.tripleTap).coerceAtLeast(0))
        binding.spinnerLongPress.setSelection(actions.indexOf(config.longPress).coerceAtLeast(0))
    }

    private fun selectedAction(spinner: Spinner): GestureAction {
        val pos = spinner.selectedItemPosition
        return actions.getOrElse(pos) { GestureAction.NONE }
    }
}
