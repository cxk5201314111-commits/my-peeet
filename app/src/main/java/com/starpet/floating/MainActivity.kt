package com.starpet.floating

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.CompoundButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.starpet.floating.databinding.ActivityMainBinding
import com.starpet.floating.databinding.DialogApiProfileEditBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_CONSOLE = 0
        const val TAB_PROFILES = 1
        const val TAB_COLLECTIONS = 2
        const val TAB_TUTORIAL = 3
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var profileAdapter: ApiProfileAdapter
    private lateinit var favoriteAdapter: FavoriteAdapter
    private lateinit var memoAdapter: MemoAdapter

    private var suppressCompanionSwitch = false
    private var suppressAppearanceListeners = false
    private var pendingSummonAfterNotificationPermission = false
    private var currentFavoriteQuery = ""

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        AppLogger.i("MainActivity", "Notification permission result: granted=$granted")
        refreshPermissionLights()
        if (!granted) {
            Toast.makeText(this, "未开启通知权限，建议开启以保持桌宠和截屏监听在后台持续存活", Toast.LENGTH_LONG).show()
        }
        if (pendingSummonAfterNotificationPermission) {
            pendingSummonAfterNotificationPermission = false
            startPetForegroundService()
        }
    }

    private val requestMediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        val state = PermissionHelper.getMediaPermissionState(this)
        AppLogger.i("MainActivity", "Media permission result: state=$state")
        refreshPermissionLights()
        when (state) {
            MediaPermissionState.FULL_GRANTED -> {
                Toast.makeText(this, "已获得全部照片读取权限，截屏自动搜题已就绪 ✨", Toast.LENGTH_SHORT).show()
            }
            MediaPermissionState.PARTIAL_GRANTED -> {
                Toast.makeText(
                    this,
                    "当前仅选择了「部分允许」，无法自动监听新截屏，请点「去修改」改为「全部允许」",
                    Toast.LENGTH_LONG
                ).show()
            }
            MediaPermissionState.DENIED -> {
                Toast.makeText(
                    this,
                    "未授予照片读取权限，若已拒绝多次请前往应用权限设置手动开启",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private val exportMarkdownLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            writeFavoritesExport(uri, asMarkdown = true)
        }
    }

    private val exportPlainTextLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            writeFavoritesExport(uri, asMarkdown = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val savedCompanion = PetRepository.loadCompanionWorkMode(this)
        PetStateManager.setCompanionWorkMode(savedCompanion)

        setupTabs()
        setupConsoleTab()
        setupProfilesTab()
        setupCollectionsTab()
        setupTutorialTab()
        observeFlows()

        handleOpenTabIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenTabIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionLights()
        refreshGestureSummary()
        refreshCustomAvatarSummary()
        refreshAppearanceUiFromRepo()
        refreshProfiles()
        refreshFavorites()
        refreshMemos()
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        val targetTab = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: -1
        if (targetTab in TAB_CONSOLE..TAB_TUTORIAL) {
            binding.mainTabLayout.getTabAt(targetTab)?.select()
            intent?.removeExtra(EXTRA_OPEN_TAB)
        }
    }

    // ==================== Tabs ====================

    private fun setupTabs() {
        showTab(TAB_CONSOLE)
        binding.mainTabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                showTab(tab?.position ?: TAB_CONSOLE)
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) = Unit
            override fun onTabReselected(tab: TabLayout.Tab?) = Unit
        })
    }

    private fun showTab(index: Int) {
        binding.tabConsole.root.visibility = if (index == TAB_CONSOLE) View.VISIBLE else View.GONE
        binding.tabProfiles.root.visibility = if (index == TAB_PROFILES) View.VISIBLE else View.GONE
        binding.tabCollections.root.visibility = if (index == TAB_COLLECTIONS) View.VISIBLE else View.GONE
        binding.tabTutorial.root.visibility = if (index == TAB_TUTORIAL) View.VISIBLE else View.GONE
    }

    // ==================== Tab 1: Console ====================

    private fun setupConsoleTab() {
        val ui = binding.tabConsole

        ui.btnSummonPet.setOnClickListener { summonPetWithChecks() }

        ui.btnRecallPet.setOnClickListener {
            stopService(Intent(this, PetService::class.java))
            Toast.makeText(this, "星宠已收回休息啦", Toast.LENGTH_SHORT).show()
        }

        ui.btnOpenFocusTimer.setOnClickListener {
            startActivity(Intent(this, FocusTimerDialogActivity::class.java))
        }

        ui.btnOpenAiChatQuick.setOnClickListener {
            startActivity(Intent(this, AiChatPopupActivity::class.java))
        }

        ui.switchCompanionWork.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCompanionSwitch) return@setOnCheckedChangeListener
            PetRepository.saveCompanionWorkMode(this, isChecked)
            PetStateManager.setCompanionWorkMode(isChecked)
            if (PetStateManager.isPetRunning.value) {
                PetStateManager.showBubble(
                    if (isChecked) "戴好耳机，陪你一起专注！" else "下班啦~ 伸个懒腰溜达一下",
                    2400L
                )
            }
            Toast.makeText(
                this,
                if (isChecked) "陪伴工作模式已开启" else "陪伴工作模式已关闭",
                Toast.LENGTH_SHORT
            ).show()
        }

        // Permission buttons
        ui.btnGrantOverlayPerm.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        ui.btnGrantMediaPerm.setOnClickListener {
            handleRequestMediaPermission()
        }

        ui.btnGrantNotificationPerm.setOnClickListener {
            handleRequestNotificationPermission()
        }

        // Screenshot auto-solve switch & mode
        ui.switchScreenshotAutoSolve.setOnCheckedChangeListener { _, _ ->
            if (!suppressAppearanceListeners) {
                saveAppearanceFromConsoleUi()
                if (ui.switchScreenshotAutoSolve.isChecked &&
                    !PermissionHelper.hasFullMediaPermission(this)
                ) {
                    Toast.makeText(
                        this,
                        "已开启截屏自动搜题，请确保上方「相册/照片读取权限」已全部允许",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        ui.rgScreenshotMode.setOnCheckedChangeListener { _, _ ->
            if (!suppressAppearanceListeners) {
                saveAppearanceFromConsoleUi()
            }
        }

        // Appearance sliders & switches
        val onSliderChange = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressAppearanceListeners) return
                saveAppearanceFromConsoleUi()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }

        ui.seekPetScale.setOnSeekBarChangeListener(onSliderChange)
        ui.seekBaseAlpha.setOnSeekBarChangeListener(onSliderChange)
        ui.seekIdleDelay.setOnSeekBarChangeListener(onSliderChange)
        ui.seekIdleAlpha.setOnSeekBarChangeListener(onSliderChange)
        ui.seekLowBatteryThreshold.setOnSeekBarChangeListener(onSliderChange)

        val onSwitchChange = CompoundButton.OnCheckedChangeListener { _, _ ->
            if (!suppressAppearanceListeners) {
                saveAppearanceFromConsoleUi()
            }
        }
        ui.switchIdleFade.setOnCheckedChangeListener(onSwitchChange)
        ui.switchWakeOnlyFirstTap.setOnCheckedChangeListener(onSwitchChange)
        ui.switchPositionLocked.setOnCheckedChangeListener(onSwitchChange)
        ui.switchEdgeHalfHide.setOnCheckedChangeListener(onSwitchChange)
        ui.switchAutoHideLandscape.setOnCheckedChangeListener(onSwitchChange)
        ui.switchLowBatteryAlert.setOnCheckedChangeListener(onSwitchChange)

        // Custom Avatar entry
        ui.btnOpenCustomAvatar.setOnClickListener {
            startActivity(Intent(this, CustomAvatarActivity::class.java))
        }

        // Gesture settings entry
        ui.btnOpenGestureSettings.setOnClickListener {
            startActivity(Intent(this, GestureSettingsActivity::class.java))
        }

        // Quick prompts save
        ui.btnSaveQuickPrompts.setOnClickListener {
            saveAppearanceFromConsoleUi()
            Toast.makeText(this, "剪贴板快译与截屏解题提示词已保存", Toast.LENGTH_SHORT).show()
        }

        // Runtime & crash log viewer
        ui.btnViewRuntimeLogs.setOnClickListener {
            showRuntimeLogsDialog()
        }

        refreshAppearanceUiFromRepo()
        refreshPermissionLights()
        refreshGestureSummary()
        refreshCustomAvatarSummary()
    }

    private fun refreshAppearanceUiFromRepo() {
        val ui = binding.tabConsole
        val cfg = PetRepository.loadAppearanceConfig(this)
        suppressAppearanceListeners = true

        ui.switchScreenshotAutoSolve.isChecked = cfg.screenshotAutoSolveEnabled
        if (cfg.screenshotMode == ScreenshotMode.FULL_SCREEN) {
            ui.rbScreenshotFull.isChecked = true
        } else {
            ui.rbScreenshotCrop.isChecked = true
        }

        ui.seekPetScale.progress = (cfg.petScalePercent - 30).coerceIn(0, 170)
        ui.tvScaleValue.text = "${cfg.petScalePercent}%"

        ui.seekBaseAlpha.progress = (cfg.baseAlphaPercent - 40).coerceIn(0, 60)
        ui.tvBaseAlphaValue.text = "${cfg.baseAlphaPercent}%"

        ui.switchIdleFade.isChecked = cfg.idleFadeEnabled
        ui.layoutIdleFadeDetails.visibility = if (cfg.idleFadeEnabled) View.VISIBLE else View.GONE
        ui.seekIdleDelay.progress = (cfg.idleFadeDelaySec - 5).coerceIn(0, 115)
        ui.tvIdleDelayValue.text = "${cfg.idleFadeDelaySec} 秒"
        ui.seekIdleAlpha.progress = (cfg.idleFadeAlphaPercent - 15).coerceIn(0, 65)
        ui.tvIdleAlphaValue.text = "${cfg.idleFadeAlphaPercent}%"
        ui.switchWakeOnlyFirstTap.isChecked = cfg.wakeOnlyOnFirstTapWhenFaded
        ui.tvWakeFirstTapDesc.text = if (cfg.wakeOnlyOnFirstTapWhenFaded) {
            "当前：首次单击仅恢复亮度（关闭则同时执行单击动作）"
        } else {
            "当前：首次单击恢复亮度并同时执行单击动作"
        }

        ui.switchPositionLocked.isChecked = cfg.positionLocked
        ui.switchEdgeHalfHide.isChecked = cfg.edgeHalfHideEnabled
        ui.switchAutoHideLandscape.isChecked = cfg.autoHideLandscape
        ui.switchLowBatteryAlert.isChecked = cfg.lowBatteryAlertEnabled
        ui.seekLowBatteryThreshold.progress = (cfg.lowBatteryThreshold - 5).coerceIn(0, 45)
        ui.seekLowBatteryThreshold.visibility = if (cfg.lowBatteryAlertEnabled) View.VISIBLE else View.GONE
        ui.tvLowBatteryValue.text = "电量低于 ${cfg.lowBatteryThreshold}% 时提醒充电（同一周期不刷屏）"

        if (!ui.etClipboardPrompt.hasFocus()) {
            ui.etClipboardPrompt.setText(cfg.clipboardPrompt)
        }
        if (!ui.etSolvePrompt.hasFocus()) {
            ui.etSolvePrompt.setText(cfg.solvePrompt)
        }

        suppressAppearanceListeners = false
    }

    private fun saveAppearanceFromConsoleUi() {
        val ui = binding.tabConsole
        val scalePct = (ui.seekPetScale.progress + 30).coerceIn(30, 200)
        val baseAlphaPct = (ui.seekBaseAlpha.progress + 40).coerceIn(40, 100)
        val idleFade = ui.switchIdleFade.isChecked
        val idleDelaySec = (ui.seekIdleDelay.progress + 5).coerceIn(5, 120)
        val idleAlphaPct = (ui.seekIdleAlpha.progress + 15).coerceIn(15, 80)
        val wakeOnly = ui.switchWakeOnlyFirstTap.isChecked
        val lowBatEnabled = ui.switchLowBatteryAlert.isChecked
        val lowBatThreshold = (ui.seekLowBatteryThreshold.progress + 5).coerceIn(5, 50)

        ui.tvScaleValue.text = "$scalePct%"
        ui.tvBaseAlphaValue.text = "$baseAlphaPct%"
        ui.layoutIdleFadeDetails.visibility = if (idleFade) View.VISIBLE else View.GONE
        ui.tvIdleDelayValue.text = "$idleDelaySec 秒"
        ui.tvIdleAlphaValue.text = "$idleAlphaPct%"
        ui.tvWakeFirstTapDesc.text = if (wakeOnly) {
            "当前：首次单击仅恢复亮度（关闭则同时执行单击动作）"
        } else {
            "当前：首次单击恢复亮度并同时执行单击动作"
        }
        ui.seekLowBatteryThreshold.visibility = if (lowBatEnabled) View.VISIBLE else View.GONE
        ui.tvLowBatteryValue.text = "电量低于 $lowBatThreshold% 时提醒充电（同一周期不刷屏）"

        val selectedMode = if (ui.rbScreenshotFull.isChecked) {
            ScreenshotMode.FULL_SCREEN
        } else {
            ScreenshotMode.CROP_REGION
        }

        val current = PetRepository.loadAppearanceConfig(this)
        val updated = current.copy(
            petScalePercent = scalePct,
            baseAlphaPercent = baseAlphaPct,
            idleFadeEnabled = idleFade,
            idleFadeDelaySec = idleDelaySec,
            idleFadeAlphaPercent = idleAlphaPct,
            wakeOnlyOnFirstTapWhenFaded = wakeOnly,
            positionLocked = ui.switchPositionLocked.isChecked,
            edgeHalfHideEnabled = ui.switchEdgeHalfHide.isChecked,
            autoHideLandscape = ui.switchAutoHideLandscape.isChecked,
            lowBatteryAlertEnabled = lowBatEnabled,
            lowBatteryThreshold = lowBatThreshold,
            screenshotAutoSolveEnabled = ui.switchScreenshotAutoSolve.isChecked,
            screenshotMode = selectedMode,
            clipboardPrompt = ui.etClipboardPrompt.text?.toString().orEmpty().trim()
                .ifBlank { PetRepository.DEFAULT_CLIPBOARD_PROMPT },
            solvePrompt = ui.etSolvePrompt.text?.toString().orEmpty().trim()
                .ifBlank { PetRepository.DEFAULT_SOLVE_PROMPT }
        )
        PetRepository.saveAppearanceConfig(this, updated)
    }

    private fun refreshPermissionLights() {
        val ui = binding.tabConsole
        val overlayOk = PermissionHelper.hasOverlayPermission(this)
        ui.dotOverlayPerm.setBackgroundResource(
            if (overlayOk) R.drawable.bg_status_dot_on else R.drawable.bg_status_dot_off
        )
        ui.tvOverlayPermStatus.text = if (overlayOk) "已开启 · 可正常召唤桌宠与悬浮框选层" else "未开启 · 点击右侧前往授权"
        ui.btnGrantOverlayPerm.text = if (overlayOk) "已开启" else "去开启"

        val mediaState = PermissionHelper.getMediaPermissionState(this)
        when (mediaState) {
            MediaPermissionState.FULL_GRANTED -> {
                ui.dotMediaPerm.setBackgroundResource(R.drawable.bg_status_dot_on)
                ui.tvMediaPermStatus.text = "已全部允许 · 可自动监听系统截屏弹出「搜一下」"
                ui.btnGrantMediaPerm.text = "已开启"
                ui.tvMediaPermTip.visibility = View.GONE
            }
            MediaPermissionState.PARTIAL_GRANTED -> {
                ui.dotMediaPerm.setBackgroundResource(R.drawable.bg_status_dot_off)
                ui.tvMediaPermStatus.text = "仅部分允许 · 无法监听新截屏，请改为「全部允许」"
                ui.btnGrantMediaPerm.text = "去修改"
                ui.tvMediaPermTip.visibility = View.VISIBLE
            }
            MediaPermissionState.DENIED -> {
                ui.dotMediaPerm.setBackgroundResource(R.drawable.bg_status_dot_off)
                ui.tvMediaPermStatus.text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    "未开启 · 监听系统截屏需要（Android 14+ 请选「全部允许」）"
                } else {
                    "未开启 · 监听系统截屏自动搜题需要"
                }
                ui.btnGrantMediaPerm.text = "去开启"
                ui.tvMediaPermTip.visibility =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) View.VISIBLE else View.GONE
            }
        }

        val notifOk = PermissionHelper.hasNotificationPermission(this)
        ui.dotNotificationPerm.setBackgroundResource(
            if (notifOk) R.drawable.bg_status_dot_on else R.drawable.bg_status_dot_off
        )
        ui.tvNotificationPermStatus.text = if (notifOk) {
            "已开启 · 静默常驻保活通知正常运行"
        } else {
            "未开启 · 建议开启以保持桌宠和截屏监听在后台存活"
        }
        ui.btnGrantNotificationPerm.text = if (notifOk) "已开启" else "去开启"
    }

    private fun handleRequestMediaPermission() {
        val state = PermissionHelper.getMediaPermissionState(this)
        val perm = PermissionHelper.requiredMediaPermission()
        when (state) {
            MediaPermissionState.FULL_GRANTED -> {
                Toast.makeText(this, "相册/照片读取权限已全部开启 ✨", Toast.LENGTH_SHORT).show()
            }
            MediaPermissionState.PARTIAL_GRANTED -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle("请改为「全部允许」")
                    .setMessage(
                        "检测到您当前选择了「仅允许访问部分照片」。\n\n" +
                            "在部分允许模式下，系统不会向星宠开放后续新生成的截屏文件。请将「照片和视频」权限修改为「全部允许」。"
                    )
                    .setPositiveButton("去系统权限设置") { _, _ -> openAppDetailsSettings() }
                    .setNeutralButton("重新弹窗选择") { _, _ ->
                        requestMediaPermissionLauncher.launch(perm)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            MediaPermissionState.DENIED -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("授予照片读取权限")
                        .setMessage(
                            "星宠通过监听系统相册中的新增截屏来触发「搜一下」小气泡，完全不依赖无障碍权限。\n\n" +
                                "Android 14 及以上系统请在接下来的弹窗中选择「全部允许」（或「始终全部允许」），否则无法监听新截屏。"
                        )
                        .setPositiveButton("去授权") { _, _ ->
                            requestMediaPermissionLauncher.launch(perm)
                        }
                        .setNeutralButton("去系统设置") { _, _ -> openAppDetailsSettings() }
                        .setNegativeButton("暂不开启", null)
                        .show()
                } else {
                    requestMediaPermissionLauncher.launch(perm)
                }
            }
        }
    }

    private fun handleRequestNotificationPermission() {
        if (PermissionHelper.hasNotificationPermission(this)) {
            Toast.makeText(this, "通知权限已开启 ✨", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("开启通知权限以稳定保活")
                    .setMessage(
                        "开启通知权限后，星宠会在通知栏显示一条静默、低优先级、不可划掉的常驻运行通知，能显著降低国产系统在后台清理桌宠和截屏监听的概率。"
                    )
                    .setPositiveButton("去授权") { _, _ ->
                        requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    .setNeutralButton("去系统通知设置") { _, _ -> openAppNotificationSettings() }
                    .setNegativeButton("取消", null)
                    .show()
            } else {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            openAppNotificationSettings()
        }
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            Toast.makeText(this, "无法直接跳转，请手动在系统设置 → 应用管理中找到星宠桌宠", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun showRuntimeLogsDialog() {
        val rawLogs = AppLogger.readLogs(this).ifBlank { "暂无运行或崩溃日志记录。" }
        val scrollView = ScrollView(this).apply {
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val tvLogs = TextView(this).apply {
            text = rawLogs
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scrollView.addView(tvLogs)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }

        MaterialAlertDialogBuilder(this)
            .setTitle("运行与崩溃日志")
            .setView(scrollView)
            .setPositiveButton("复制日志") { _, _ ->
                copyToClipboard("starpet_logs", rawLogs)
                Toast.makeText(this, "已复制全部日志到剪贴板", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("清空日志") { _, _ ->
                AppLogger.clearLogs(this)
                Toast.makeText(this, "日志已清空", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun refreshGestureSummary() {
        val g = PetRepository.loadGestureConfig(this)
        binding.tabConsole.tvGestureSummary.text =
            "单击：${g.singleTap.label}\n" +
                "双击：${g.doubleTap.label}\n" +
                "三击：${g.tripleTap.label}\n" +
                "长按：${g.longPress.label}"
    }

    private fun refreshCustomAvatarSummary() {
        val avatarCfg = PetRepository.loadCustomAvatarConfig(this)
        binding.tabConsole.tvCustomAvatarSummary.text = avatarCfg.getSummaryText()
    }

    private fun summonPetWithChecks() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启“悬浮窗（显示在其他应用上层）”权限", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !PermissionHelper.hasNotificationPermission(this)
        ) {
            pendingSummonAfterNotificationPermission = true
            requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        startPetForegroundService()
    }

    private fun startPetForegroundService() {
        val intent = Intent(this, PetService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "星宠已召唤到桌面 ✨", Toast.LENGTH_SHORT).show()
    }

    // ==================== Tab 2: API Profiles ====================

    private fun setupProfilesTab() {
        val ui = binding.tabProfiles

        ui.chipTplDeepSeekChat.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.DEEPSEEK_CHAT)
        }
        ui.chipTplDeepSeekReasoner.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.DEEPSEEK_REASONER)
        }
        ui.chipTplHunyuanFlash.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.HUNYUAN_FLASH)
        }
        ui.chipTplZhipuFlash.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.ZHIPU_FLASH)
        }
        ui.chipTplGoogleAiStudio.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.GOOGLE_AI_STUDIO)
        }
        ui.chipTplCustom.setOnClickListener {
            showEditProfileDialog(existing = null, template = ApiTemplate.CUSTOM)
        }

        profileAdapter = ApiProfileAdapter(
            onEdit = { profile -> showEditProfileDialog(existing = profile, template = null) },
            onDuplicate = { profile ->
                PetRepository.duplicateApiProfile(this, profile.id)
                refreshProfiles()
                Toast.makeText(this, "已复制档案：${profile.name}", Toast.LENGTH_SHORT).show()
            },
            onDelete = { profile ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("删除接口档案")
                    .setMessage("确定删除「${profile.name}」吗？")
                    .setPositiveButton("删除") { _, _ ->
                        PetRepository.deleteApiProfile(this, profile.id)
                        refreshProfiles()
                        Toast.makeText(this, "已删除档案", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            },
            onSetChatDefault = { profile ->
                PetRepository.setDefaultChatProfileId(this, profile.id)
                refreshProfiles()
                Toast.makeText(this, "已将「${profile.name}」设为日常默认档案", Toast.LENGTH_SHORT).show()
            },
            onSetVisionDefault = { profile ->
                if (!profile.supportsVision) {
                    Toast.makeText(
                        this,
                        "该档案未勾选「支持看图」，请先点编辑开启多模态开关再设为看图默认",
                        Toast.LENGTH_LONG
                    ).show()
                    return@ApiProfileAdapter
                }
                PetRepository.setDefaultVisionProfileId(this, profile.id)
                refreshProfiles()
                Toast.makeText(this, "已将「${profile.name}」设为截屏/看图解题默认档案", Toast.LENGTH_SHORT).show()
            },
            onTest = { profile ->
                runProfileConnectionTest(profile)
            }
        )

        ui.rvApiProfiles.layoutManager = LinearLayoutManager(this)
        ui.rvApiProfiles.adapter = profileAdapter
        refreshProfiles()
    }

    private fun refreshProfiles() {
        val ui = binding.tabProfiles
        val profiles = PetRepository.getApiProfiles(this)
        val chatDefault = PetRepository.getDefaultChatProfile(this)
        val visionDefault = PetRepository.getDefaultVisionProfile(this)

        ui.tvChatRouteSummary.text = if (chatDefault != null) {
            val keyHint = if (chatDefault.apiKey.isBlank()) "（未填 Key）" else ""
            "日常文字聊天：${chatDefault.name} · ${chatDefault.model}$keyHint"
        } else {
            "日常文字聊天：尚未配置档案"
        }

        ui.tvVisionRouteSummary.text = if (visionDefault != null) {
            val keyHint = if (visionDefault.apiKey.isBlank()) "（未填 Key）" else ""
            "截屏/看图解题：${visionDefault.name} · ${visionDefault.model}$keyHint"
        } else {
            "截屏/看图解题：未指定（请勾选支持看图的档案并点「设为看图」，避免发图给纯文本模型报错 400）"
        }

        ui.tvProfilesCountHeader.text = "已保存接口档案（${profiles.size}）"
        ui.tvProfilesEmpty.visibility = if (profiles.isEmpty()) View.VISIBLE else View.GONE
        ui.rvApiProfiles.visibility = if (profiles.isEmpty()) View.GONE else View.VISIBLE

        profileAdapter.submitData(
            profiles = profiles,
            chatDefaultId = chatDefault?.id,
            visionDefaultId = visionDefault?.id
        )
    }

    private fun showEditProfileDialog(existing: ApiProfile?, template: ApiTemplate?) {
        val dialogBinding = DialogApiProfileEditBinding.inflate(LayoutInflater.from(this))
        val isNew = existing == null

        if (existing != null) {
            dialogBinding.etEditProfileName.setText(existing.name)
            dialogBinding.etEditApiKey.setText(existing.apiKey)
            dialogBinding.etEditBaseUrl.setText(existing.baseUrl)
            dialogBinding.etEditModel.setText(existing.model)
            dialogBinding.etEditSystemPrompt.setText(existing.systemPrompt)
            dialogBinding.switchEditSupportsVision.isChecked = existing.supportsVision
        } else if (template != null) {
            dialogBinding.etEditProfileName.setText(template.defaultName)
            dialogBinding.etEditBaseUrl.setText(template.defaultUrl)
            dialogBinding.etEditModel.setText(template.defaultModel)
            dialogBinding.etEditSystemPrompt.setText(PetRepository.DEFAULT_SYSTEM_PROMPT)
            dialogBinding.switchEditSupportsVision.isChecked = template.defaultSupportsVision
        }

        dialogBinding.btnEditResetPrompt.setOnClickListener {
            dialogBinding.etEditSystemPrompt.setText(PetRepository.DEFAULT_SYSTEM_PROMPT)
        }

        fun buildDraftProfile(): ApiProfile {
            return ApiProfile(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = dialogBinding.etEditProfileName.text?.toString().orEmpty().trim(),
                baseUrl = dialogBinding.etEditBaseUrl.text?.toString().orEmpty().trim(),
                apiKey = dialogBinding.etEditApiKey.text?.toString().orEmpty().trim(),
                model = dialogBinding.etEditModel.text?.toString().orEmpty().trim(),
                systemPrompt = dialogBinding.etEditSystemPrompt.text?.toString().orEmpty().trim()
                    .ifBlank { PetRepository.DEFAULT_SYSTEM_PROMPT },
                supportsVision = dialogBinding.switchEditSupportsVision.isChecked
            )
        }

        dialogBinding.btnEditTestConnection.setOnClickListener {
            val draft = buildDraftProfile()
            runProfileConnectionTest(draft, testButton = dialogBinding.btnEditTestConnection)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (isNew) "新建 API 接口档案" else "编辑 API 接口档案")
            .setView(dialogBinding.root)
            .setPositiveButton("保存") { _, _ ->
                val saved = PetRepository.saveApiProfile(this, buildDraftProfile())
                refreshProfiles()
                Toast.makeText(this, "已保存档案：${saved.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun runProfileConnectionTest(
        profile: ApiProfile,
        testButton: com.google.android.material.button.MaterialButton? = null
    ) {
        if (profile.apiKey.isBlank()) {
            Toast.makeText(this, "请先填写 API Key 再测试连接", Toast.LENGTH_SHORT).show()
            return
        }
        if (profile.baseUrl.isBlank() || profile.model.isBlank()) {
            Toast.makeText(this, "请先填写完整的 Base URL 与 Model 名称", Toast.LENGTH_SHORT).show()
            return
        }

        testButton?.isEnabled = false
        testButton?.text = "测试中..."
        Toast.makeText(this, "正在测试「${profile.name}」连通性...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val result = AiClient.testConnection(profile)
            testButton?.isEnabled = true
            testButton?.text = "测试连接"
            when (result) {
                is AiResult.Success -> {
                    val preview = result.reply.replace("\n", " ").take(40)
                    val visionNote = if (profile.supportsVision) {
                        "\n（提示：连通性测试使用纯文本探活；已勾选多模态，截屏/选图解题时将支持看图路由）"
                    } else {
                        ""
                    }
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("连接成功（HTTP ${result.httpCode}）")
                        .setMessage("档案：${profile.name}\n模型返回：$preview$visionNote")
                        .setPositiveButton("太棒了", null)
                        .show()
                }

                is AiResult.Error -> {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("连接失败")
                        .setMessage("档案：${profile.name}\n错误信息：${result.message}\n\n可前往「教程 → 常见报错速查表」排查原因。")
                        .setPositiveButton("知道了", null)
                        .show()
                }
            }
        }
    }

    // ==================== Tab 3: Collections ====================

    private fun setupCollectionsTab() {
        val ui = binding.tabCollections

        favoriteAdapter = FavoriteAdapter(
            onViewFull = { item -> showFavoriteDetailDialog(item) },
            onCopy = { item ->
                copyToClipboard("favorite", "${item.questionSummary}\n\n${item.answerContent}")
                Toast.makeText(this, "已复制收藏内容", Toast.LENGTH_SHORT).show()
            },
            onDelete = { item ->
                PetRepository.deleteFavorite(this, item.id)
                refreshFavorites()
                Toast.makeText(this, "已删除收藏", Toast.LENGTH_SHORT).show()
            }
        )
        ui.rvFavorites.layoutManager = LinearLayoutManager(this)
        ui.rvFavorites.adapter = favoriteAdapter

        ui.etSearchFavorites.doAfterTextChanged { editable ->
            currentFavoriteQuery = editable?.toString().orEmpty().trim()
            refreshFavorites()
        }

        ui.btnExportFavoritesMd.setOnClickListener {
            val items = getFilteredFavorites()
            if (items.isEmpty()) {
                Toast.makeText(this, "当前没有可导出的收藏记录", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            exportMarkdownLauncher.launch("星宠错题收藏_$stamp.md")
        }

        ui.btnExportFavoritesTxt.setOnClickListener {
            val items = getFilteredFavorites()
            if (items.isEmpty()) {
                Toast.makeText(this, "当前没有可导出的收藏记录", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            exportPlainTextLauncher.launch("星宠错题收藏_$stamp.txt")
        }

        // Memos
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
        ui.rvMemos.layoutManager = LinearLayoutManager(this)
        ui.rvMemos.adapter = memoAdapter
        ui.btnOpenMemoPopup.setOnClickListener {
            startActivity(Intent(this, MemoPopupActivity::class.java))
        }

        // Word banks
        loadWordBanksIntoInputs()
        ui.btnSaveWordBanks.setOnClickListener {
            PetRepository.saveBanterLines(this, ui.etBanterLines.text?.toString().orEmpty())
            PetRepository.saveQuickPhrases(this, ui.etQuickPhrases.text?.toString().orEmpty())
            Toast.makeText(this, "吐槽词库与常用短语已保存", Toast.LENGTH_SHORT).show()
        }
        ui.btnResetWordBanks.setOnClickListener {
            PetRepository.resetWordBanks(this)
            loadWordBanksIntoInputs()
            Toast.makeText(this, "已恢复默认词库", Toast.LENGTH_SHORT).show()
        }

        refreshFavorites()
        refreshMemos()
    }

    private fun getFilteredFavorites(): List<FavoriteItem> {
        val all = PetRepository.getFavorites(this)
        if (currentFavoriteQuery.isBlank()) return all
        val q = currentFavoriteQuery.lowercase(Locale.ROOT)
        return all.filter { item ->
            item.questionSummary.lowercase(Locale.ROOT).contains(q) ||
                item.answerContent.lowercase(Locale.ROOT).contains(q) ||
                item.modelName.lowercase(Locale.ROOT).contains(q)
        }
    }

    private fun refreshFavorites() {
        val ui = binding.tabCollections
        val filtered = getFilteredFavorites()
        val totalCount = PetRepository.getFavorites(this).size
        favoriteAdapter.submitList(filtered)
        ui.tvFavoritesHeader.text = if (currentFavoriteQuery.isBlank()) {
            "错题与 AI 收藏（$totalCount）"
        } else {
            "错题与 AI 收藏（${filtered.size}/$totalCount）"
        }
        ui.tvFavoritesEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        ui.rvFavorites.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showFavoriteDetailDialog(item: FavoriteItem) {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val meta = buildString {
            append("时间：${fmt.format(Date(item.createdAt))}")
            if (item.modelName.isNotBlank()) append("\n模型：${item.modelName}")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(item.questionSummary)
            .setMessage("$meta\n\n${item.answerContent}")
            .setPositiveButton("复制全文") { _, _ ->
                copyToClipboard("favorite", "${item.questionSummary}\n\n${item.answerContent}")
                Toast.makeText(this, "已复制收藏全文", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun writeFavoritesExport(uri: Uri, asMarkdown: Boolean) {
        val items = getFilteredFavorites()
        val content = if (asMarkdown) {
            PetRepository.buildFavoritesMarkdown(items)
        } else {
            PetRepository.buildFavoritesPlainText(items)
        }
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            Toast.makeText(this, "已成功导出 ${items.size} 条收藏记录 ✨", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "导出失败：${e.localizedMessage ?: "无法写入文件"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshMemos() {
        val ui = binding.tabCollections
        val memos = PetRepository.getMemos(this)
        memoAdapter.submitList(memos)
        ui.tvMemoHeader.text = "闪念笔记（${memos.size}）"
        ui.tvMemoEmpty.visibility = if (memos.isEmpty()) View.VISIBLE else View.GONE
        ui.rvMemos.visibility = if (memos.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun loadWordBanksIntoInputs() {
        val ui = binding.tabCollections
        ui.etBanterLines.setText(PetRepository.getBanterLines(this).joinToString("\n"))
        ui.etQuickPhrases.setText(PetRepository.getQuickPhrases(this).joinToString("\n"))
    }

    // ==================== Tab 4: Offline Tutorial ====================

    private fun setupTutorialTab() {
        val ui = binding.tabTutorial
        ui.contentTutorialSetup.text = TutorialContent.setupGuide
        ui.contentTutorialApi.text = TutorialContent.apiGuide
        ui.contentTutorialErrors.text = TutorialContent.errorGuide

        bindCollapsibleSection(ui.headerTutorialSetup, ui.contentTutorialSetup, ui.arrowTutorialSetup)
        bindCollapsibleSection(ui.headerTutorialApi, ui.contentTutorialApi, ui.arrowTutorialApi)
        bindCollapsibleSection(ui.headerTutorialErrors, ui.contentTutorialErrors, ui.arrowTutorialErrors)
    }

    private fun bindCollapsibleSection(header: View, content: TextView, arrow: TextView) {
        header.setOnClickListener {
            val isVisible = content.visibility == View.VISIBLE
            content.visibility = if (isVisible) View.GONE else View.VISIBLE
            arrow.text = if (isVisible) "▸ 展开" else "▾ 收起"
        }
    }

    // ==================== Reactive Flows ====================

    private fun observeFlows() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        PetStateManager.isPetRunning,
                        PetStateManager.isPetHiddenByUser,
                        PetStateManager.state,
                        PetStateManager.focusTimerRemainingSec
                    ) { running, hidden, state, remainingSec ->
                        if (!running) {
                            "状态：未召唤"
                        } else if (hidden) {
                            "状态：运行中 · 已隐藏（可在通知栏恢复）"
                        } else if (remainingSec > 0) {
                            val m = remainingSec / 60
                            val s = remainingSec % 60
                            String.format(Locale.US, "状态：专注倒计时 %02d:%02d", m, s)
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
                        binding.tabConsole.tvPetStatus.text = statusText
                    }
                }

                launch {
                    PetStateManager.focusTimerRemainingSec.collect { remaining ->
                        binding.tabConsole.btnOpenFocusTimer.text = if (remaining > 0) {
                            val m = remaining / 60
                            val s = remaining % 60
                            String.format(Locale.US, "⏱ 专注中 %02d:%02d", m, s)
                        } else {
                            "⏱ 专注倒计时"
                        }
                    }
                }

                launch {
                    PetStateManager.isCompanionWorkMode.collect { enabled ->
                        val sw = binding.tabConsole.switchCompanionWork
                        if (sw.isChecked != enabled) {
                            suppressCompanionSwitch = true
                            sw.isChecked = enabled
                            suppressCompanionSwitch = false
                        }
                    }
                }

                launch {
                    PetStateManager.appearanceVersion.collect {
                        refreshAppearanceUiFromRepo()
                    }
                }

                launch {
                    PetStateManager.avatarVersion.collect {
                        refreshCustomAvatarSummary()
                    }
                }

                launch {
                    PetStateManager.profilesVersion.collect {
                        refreshProfiles()
                    }
                }

                launch {
                    PetStateManager.favoritesVersion.collect {
                        refreshFavorites()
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
