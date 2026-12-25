package com.starpet.floating

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.starpet.floating.databinding.ActivityMainBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var memoAdapter: MemoAdapter
    private var selectedPreset: AiPreset = AiPreset.DEEPSEEK_CHAT
    private var suppressPresetListener = false
    private var suppressSwitchListener = false
    private var pendingSummonAfterNotificationPermission = false

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "未开启通知权限，桌宠仍可正常运行（建议开启以免后台被回收）", Toast.LENGTH_SHORT).show()
        }
        if (pendingSummonAfterNotificationPermission) {
            pendingSummonAfterNotificationPermission = false
            startPetForegroundService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val savedCompanion = PetRepository.loadCompanionWorkMode(this)
        PetStateManager.setCompanionWorkMode(savedCompanion)

        setupPetControls()
        setupAiConfigSection()
        setupMemoSection()
        setupWordBankSection()
        observeFlows()
    }

    override fun onResume() {
        super.onResume()
        refreshMemos()
    }

    private fun setupPetControls() {
        binding.btnSummonPet.setOnClickListener {
            summonPetWithChecks()
        }

        binding.btnRecallPet.setOnClickListener {
            stopService(Intent(this, PetService::class.java))
            Toast.makeText(this, "星宠已收回休息啦", Toast.LENGTH_SHORT).show()
        }

        binding.switchCompanionWork.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            PetRepository.saveCompanionWorkMode(this, isChecked)
            PetStateManager.setCompanionWorkMode(isChecked)
            val msg = if (isChecked) {
                "陪伴工作模式已开启，星宠陪你一起加油！"
            } else {
                "陪伴工作模式已关闭，星宠恢复自由溜达"
            }
            if (PetStateManager.isPetRunning.value) {
                PetStateManager.showBubble(
                    if (isChecked) "戴好耳机，陪你一起专注！" else "下班啦~ 伸个懒腰溜达一下",
                    2500L
                )
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun summonPetWithChecks() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启“悬浮窗（显示在其他应用上层）”权限", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingSummonAfterNotificationPermission = true
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }

        startPetForegroundService()
    }

    private fun startPetForegroundService() {
        val intent = Intent(this, PetService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "星宠已召唤到桌面 ✨", Toast.LENGTH_SHORT).show()
    }

    private fun setupAiConfigSection() {
        val config = PetRepository.loadAiConfig(this)
        selectedPreset = config.preset
        suppressPresetListener = true
        when (config.preset) {
            AiPreset.DEEPSEEK_CHAT -> binding.chipDeepSeekChat.isChecked = true
            AiPreset.DEEPSEEK_REASONER -> binding.chipDeepSeekReasoner.isChecked = true
            AiPreset.HUNYUAN_FLASH -> binding.chipHunyuanFlash.isChecked = true
            AiPreset.CUSTOM -> binding.chipCustom.isChecked = true
        }
        suppressPresetListener = false

        binding.etApiKey.setText(config.apiKey)
        binding.etBaseUrl.setText(config.baseUrl)
        binding.etModel.setText(config.model)
        binding.etSystemPrompt.setText(config.systemPrompt)

        binding.chipGroupPresets.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressPresetListener || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val preset = when (checkedIds.first()) {
                R.id.chipDeepSeekChat -> AiPreset.DEEPSEEK_CHAT
                R.id.chipDeepSeekReasoner -> AiPreset.DEEPSEEK_REASONER
                R.id.chipHunyuanFlash -> AiPreset.HUNYUAN_FLASH
                else -> AiPreset.CUSTOM
            }
            selectedPreset = preset
            if (preset != AiPreset.CUSTOM) {
                binding.etBaseUrl.setText(preset.defaultUrl)
                binding.etModel.setText(preset.defaultModel)
            }
        }

        binding.btnSaveAiConfig.setOnClickListener {
            val current = readAiConfigFromInputs()
            PetRepository.saveAiConfig(this, current)
            Toast.makeText(this, "AI 接口配置已保存", Toast.LENGTH_SHORT).show()
        }

        binding.btnResetPrompt.setOnClickListener {
            binding.etSystemPrompt.setText(PetRepository.DEFAULT_SYSTEM_PROMPT)
            Toast.makeText(this, "已恢复默认星宠人设，别忘了保存配置", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestConnection.setOnClickListener {
            val current = readAiConfigFromInputs()
            PetRepository.saveAiConfig(this, current)
            if (current.apiKey.isBlank()) {
                Toast.makeText(this, "请先填写 API Key 再测试连接", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.btnTestConnection.isEnabled = false
            binding.btnTestConnection.text = "测试中..."
            lifecycleScope.launch {
                val result = AiClient.testConnection(current)
                binding.btnTestConnection.isEnabled = true
                binding.btnTestConnection.text = "测试连接"
                when (result) {
                    is AiResult.Success -> {
                        val preview = result.reply.replace("\n", " ").take(42)
                        Toast.makeText(
                            this@MainActivity,
                            "连接成功（HTTP ${result.httpCode}）：$preview",
                            Toast.LENGTH_LONG
                        ).show()
                    }

                    is AiResult.Error -> {
                        Toast.makeText(
                            this@MainActivity,
                            "连接失败：${result.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun readAiConfigFromInputs(): AiConfig {
        return AiConfig(
            preset = selectedPreset,
            apiKey = binding.etApiKey.text?.toString().orEmpty().trim(),
            baseUrl = binding.etBaseUrl.text?.toString().orEmpty().trim(),
            model = binding.etModel.text?.toString().orEmpty().trim(),
            systemPrompt = binding.etSystemPrompt.text?.toString().orEmpty().trim()
                .ifBlank { PetRepository.DEFAULT_SYSTEM_PROMPT }
        )
    }

    private fun setupMemoSection() {
        memoAdapter = MemoAdapter(
            onCopy = { memo ->
                copyToClipboard("memo", memo.content)
                Toast.makeText(this, "已复制闪念内容", Toast.LENGTH_SHORT).show()
            },
            onDelete = { memo ->
                PetRepository.deleteMemo(this, memo.id)
                refreshMemos()
                Toast.makeText(this, "已删除闪念", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvMemos.layoutManager = LinearLayoutManager(this)
        binding.rvMemos.adapter = memoAdapter

        binding.btnOpenMemoPopup.setOnClickListener {
            startActivity(Intent(this, MemoPopupActivity::class.java))
        }
        refreshMemos()
    }

    private fun refreshMemos() {
        val memos = PetRepository.getMemos(this)
        memoAdapter.submitList(memos)
        binding.tvMemoHeader.text = "闪念笔记（${memos.size}）"
        binding.tvMemoEmpty.visibility = if (memos.isEmpty()) View.VISIBLE else View.GONE
        binding.rvMemos.visibility = if (memos.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun setupWordBankSection() {
        loadWordBanksIntoInputs()

        binding.btnSaveWordBanks.setOnClickListener {
            PetRepository.saveBanterLines(this, binding.etBanterLines.text?.toString().orEmpty())
            PetRepository.saveQuickPhrases(this, binding.etQuickPhrases.text?.toString().orEmpty())
            Toast.makeText(this, "吐槽词库与常用短语已保存", Toast.LENGTH_SHORT).show()
        }

        binding.btnResetWordBanks.setOnClickListener {
            PetRepository.resetWordBanks(this)
            loadWordBanksIntoInputs()
            Toast.makeText(this, "已恢复默认词库", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadWordBanksIntoInputs() {
        binding.etBanterLines.setText(PetRepository.getBanterLines(this).joinToString("\n"))
        binding.etQuickPhrases.setText(PetRepository.getQuickPhrases(this).joinToString("\n"))
    }

    private fun observeFlows() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        PetStateManager.isPetRunning,
                        PetStateManager.state
                    ) { running, state ->
                        if (!running) {
                            "状态：未召唤"
                        } else {
                            val label = when (state) {
                                PetState.IDLE -> "运行中 · 待机溜达"
                                PetState.WAKE -> "运行中 · 互动唤醒"
                                PetState.WORK -> "运行中 · 专注工作"
                                PetState.GENERATING -> "运行中 · AI 思考中"
                                PetState.DONE -> "运行中 · 搞定庆祝"
                            }
                            "状态：$label"
                        }
                    }.collect { statusText ->
                        binding.tvPetStatus.text = statusText
                    }
                }

                launch {
                    PetStateManager.isCompanionWorkMode.collect { enabled ->
                        if (binding.switchCompanionWork.isChecked != enabled) {
                            suppressSwitchListener = true
                            binding.switchCompanionWork.isChecked = enabled
                            suppressSwitchListener = false
                        }
                    }
                }

                launch {
                    PetStateManager.memoVersion.collect {
                        refreshMemos()
                    }
                }
            }
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
