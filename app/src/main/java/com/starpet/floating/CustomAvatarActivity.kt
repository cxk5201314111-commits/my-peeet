package com.starpet.floating

import android.graphics.Bitmap
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.starpet.floating.databinding.ActivityCustomAvatarBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CustomAvatarActivity : AppCompatActivity() {

    private data class SlotUiHolder(
        val state: PetState,
        val title: String,
        val defaultDrawableRes: Int,
        val ivThumb: ImageView,
        val tvStatus: TextView,
        val btnClear: MaterialButton
    )

    private lateinit var binding: ActivityCustomAvatarBinding
    private lateinit var draftConfig: CustomAvatarConfig
    private var suppressUiListeners = false
    private var pendingPickState: PetState? = null
    private var didSaveOrReset = false

    private val slotHolders = mutableMapOf<PetState, SlotUiHolder>()
    private val previewBitmaps = mutableListOf<Bitmap>()
    private var activePreviewDrawable: Drawable? = null

    private val pickSingleMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importSelectedUri(uri, targetState = null)
        }
    }

    private val pickStateMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val state = pendingPickState
        pendingPickState = null
        if (uri != null && state != null) {
            importSelectedUri(uri, targetState = state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCustomAvatarBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val saved = PetRepository.loadCustomAvatarConfig(this)
        // If user currently uses DEFAULT, default radio to SINGLE_MEDIA when opening editor so UI is ready
        draftConfig = if (saved.mode == CustomAvatarMode.DEFAULT) {
            saved.copy(mode = CustomAvatarMode.SINGLE_MEDIA)
        } else {
            saved
        }

        binding.btnAvatarBack.setOnClickListener { finish() }

        setupStateSlotRows()
        setupControls()
        renderAllUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        recyclePreviewResources()
        // If user backed out without saving, purge any unreferenced staged files
        if (!didSaveOrReset) {
            val saved = PetRepository.loadCustomAvatarConfig(this)
            CustomAvatarHelper.cleanupUnusedFiles(this, collectReferencedPaths(saved))
        }
    }

    private fun setupControls() {
        binding.rgAvatarMode.setOnCheckedChangeListener { _, checkedId ->
            if (suppressUiListeners) return@setOnCheckedChangeListener
            val nextMode = if (checkedId == R.id.rbModePerState) {
                CustomAvatarMode.PER_STATE
            } else {
                CustomAvatarMode.SINGLE_MEDIA
            }
            draftConfig = draftConfig.copy(mode = nextMode)
            renderAllUi()
        }

        binding.btnPickSingleMedia.setOnClickListener {
            pickSingleMediaLauncher.launch(arrayOf("image/*"))
        }

        binding.btnClearSingleMedia.setOnClickListener {
            draftConfig = draftConfig.copy(singleMedia = null)
            renderAllUi()
        }

        binding.switchRemoveWhiteBg.setOnCheckedChangeListener { _, isChecked ->
            if (suppressUiListeners) return@setOnCheckedChangeListener
            draftConfig = draftConfig.copy(removeWhiteBackground = isChecked)
            renderAllUi()
        }

        binding.btnResetDefaultAvatar.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认形象")
                .setMessage("确定清空全部自定义形象配置与本地缓存，并还原为内置默认星宠吗？")
                .setPositiveButton("恢复默认") { _, _ ->
                    resetToDefaultAvatar()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnSaveCustomAvatar.setOnClickListener {
            saveAndApplyAvatar()
        }
    }

    private fun setupStateSlotRows() {
        val slotsMeta = listOf(
            Triple(PetState.IDLE, "待机（默认 · 兼未填槽位兜底）", R.drawable.pet_idle_01),
            Triple(PetState.WAKE, "唤醒（轻触 / 拖动互动）", R.drawable.pet_wake_01),
            Triple(PetState.WORK, "工作（陪伴模式 / 专注计时）", R.drawable.pet_work_01),
            Triple(PetState.GENERATING, "生成（AI 思考解题中）", R.drawable.pet_gen_01),
            Triple(PetState.DONE, "完成（回复 / 专注完成）", R.drawable.pet_done_01)
        )

        binding.layoutStateSlotsContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        slotsMeta.forEach { (state, title, defaultRes) ->
            val row = inflater.inflate(
                R.layout.item_avatar_state_slot,
                binding.layoutStateSlotsContainer,
                false
            )
            val ivThumb = row.findViewById<ImageView>(R.id.ivSlotThumb)
            val tvName = row.findViewById<TextView>(R.id.tvSlotName)
            val tvStatus = row.findViewById<TextView>(R.id.tvSlotStatus)
            val btnPick = row.findViewById<MaterialButton>(R.id.btnSlotPick)
            val btnClear = row.findViewById<MaterialButton>(R.id.btnSlotClear)

            tvName.text = title
            ivThumb.setImageResource(defaultRes)

            btnPick.setOnClickListener {
                pendingPickState = state
                pickStateMediaLauncher.launch(arrayOf("image/*", "video/mp4"))
            }

            btnClear.setOnClickListener {
                val updatedMap = draftConfig.stateSlots.toMutableMap()
                updatedMap.remove(state)
                draftConfig = draftConfig.copy(stateSlots = updatedMap)
                renderAllUi()
            }

            binding.layoutStateSlotsContainer.addView(row)
            slotHolders[state] = SlotUiHolder(
                state = state,
                title = title,
                defaultDrawableRes = defaultRes,
                ivThumb = ivThumb,
                tvStatus = tvStatus,
                btnClear = btnClear
            )
        }
    }

    private fun importSelectedUri(uri: Uri, targetState: PetState?) {
        val allowVideo = targetState != null
        val slotKey = targetState?.name?.lowercase() ?: "single"
        Toast.makeText(this, "正在导入并处理素材...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                CustomAvatarHelper.importMediaToPrivateDir(
                    context = this@CustomAvatarActivity,
                    uri = uri,
                    slotKey = slotKey,
                    allowVideo = allowVideo
                )
            }
            result.onSuccess { newSlot ->
                if (targetState == null) {
                    draftConfig = draftConfig.copy(
                        mode = CustomAvatarMode.SINGLE_MEDIA,
                        singleMedia = newSlot
                    )
                } else {
                    val updated = draftConfig.stateSlots.toMutableMap()
                    updated[targetState] = newSlot
                    draftConfig = draftConfig.copy(
                        mode = CustomAvatarMode.PER_STATE,
                        stateSlots = updated
                    )
                }
                renderAllUi()
                Toast.makeText(
                    this@CustomAvatarActivity,
                    "素材已导入（${newSlot.mediaType.label}），点底部「保存并立即生效」即可应用 ✨",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                AppLogger.e("CustomAvatarActivity", "Failed to import custom avatar media", err)
                Toast.makeText(
                    this@CustomAvatarActivity,
                    err.message ?: "导入素材失败，请换一个文件重试",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun renderAllUi() {
        suppressUiListeners = true
        val isPerState = draftConfig.mode == CustomAvatarMode.PER_STATE
        binding.rbModeSingle.isChecked = !isPerState
        binding.rbModePerState.isChecked = isPerState
        binding.cardModeSingle.visibility = if (isPerState) View.GONE else View.VISIBLE
        binding.cardModePerState.visibility = if (isPerState) View.VISIBLE else View.GONE
        binding.switchRemoveWhiteBg.isChecked = draftConfig.removeWhiteBackground
        suppressUiListeners = false

        // Mode A status
        val single = draftConfig.singleMedia
        if (single != null && File(single.filePath).exists()) {
            binding.tvSingleMediaStatus.text = "已选素材：${single.mediaType.label} · ${single.displayName.ifBlank { File(single.filePath).name }}"
            binding.btnClearSingleMedia.visibility = View.VISIBLE
        } else {
            binding.tvSingleMediaStatus.text = "尚未选择图片或 GIF（未选时保持内置默认形象）"
            binding.btnClearSingleMedia.visibility = View.GONE
        }

        // Mode B slot labels
        val hasIdleCustom = draftConfig.stateSlots[PetState.IDLE]?.let { File(it.filePath).exists() } == true
        slotHolders.values.forEach { holder ->
            val slot = draftConfig.stateSlots[holder.state]
            if (slot != null && File(slot.filePath).exists()) {
                val name = slot.displayName.ifBlank { File(slot.filePath).name }
                holder.tvStatus.text = "已自定义（${slot.mediaType.label}）：$name"
                holder.btnClear.visibility = View.VISIBLE
            } else {
                holder.tvStatus.text = if (holder.state != PetState.IDLE && hasIdleCustom) {
                    "未设置 · 将自动使用「待机」自定义素材兜底"
                } else {
                    "未设置 · 将使用内置默认星宠"
                }
                holder.btnClear.visibility = View.GONE
            }
        }

        // Header summary & async thumbnails/main preview
        val effectiveConfig = computeEffectiveSaveConfig()
        binding.tvPreviewTitle.text = effectiveConfig.getSummaryText()
        refreshPreviewsAsync(effectiveConfig)
    }

    private fun refreshPreviewsAsync(config: CustomAvatarConfig) {
        val removeWhiteBg = config.removeWhiteBackground
        val mainSlot = when (config.mode) {
            CustomAvatarMode.DEFAULT -> null
            CustomAvatarMode.SINGLE_MEDIA -> config.singleMedia
            CustomAvatarMode.PER_STATE -> config.stateSlots[PetState.IDLE] ?: config.stateSlots.values.firstOrNull()
        }
        val stateSlotsSnapshot = config.stateSlots.toMap()

        lifecycleScope.launch {
            val loadedMainDrawable: Drawable?
            val loadedMainBitmap: Bitmap?
            if (mainSlot != null && File(mainSlot.filePath).exists()) {
                if (mainSlot.mediaType == CustomMediaType.GIF && !removeWhiteBg && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    loadedMainDrawable = withContext(Dispatchers.IO) {
                        CustomAvatarHelper.decodeGifDrawableNative(File(mainSlot.filePath), maxSidePx = 300)
                    }
                    loadedMainBitmap = if (loadedMainDrawable == null) {
                        withContext(Dispatchers.IO) {
                            CustomAvatarHelper.loadPreviewThumbnail(mainSlot, removeWhiteBg = false, maxSidePx = 300)
                        }
                    } else null
                } else {
                    loadedMainDrawable = null
                    loadedMainBitmap = withContext(Dispatchers.IO) {
                        CustomAvatarHelper.loadPreviewThumbnail(mainSlot, removeWhiteBg = removeWhiteBg, maxSidePx = 300)
                    }
                }
            } else {
                loadedMainDrawable = null
                loadedMainBitmap = null
            }

            val loadedSlotThumbs = withContext(Dispatchers.IO) {
                stateSlotsSnapshot.mapValues { (_, slot) ->
                    CustomAvatarHelper.loadPreviewThumbnail(slot, removeWhiteBg = removeWhiteBg, maxSidePx = 140)
                }
            }

            if (isFinishing || isDestroyed) {
                loadedMainBitmap?.let { if (!it.isRecycled) it.recycle() }
                loadedSlotThumbs.values.forEach { it?.let { b -> if (!b.isRecycled) b.recycle() } }
                return@launch
            }

            recyclePreviewResources()

            // Main preview
            when {
                loadedMainDrawable != null -> {
                    activePreviewDrawable = loadedMainDrawable
                    binding.ivAvatarPreview.setImageDrawable(loadedMainDrawable)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && loadedMainDrawable is AnimatedImageDrawable) {
                        loadedMainDrawable.start()
                    }
                }
                loadedMainBitmap != null -> {
                    previewBitmaps.add(loadedMainBitmap)
                    binding.ivAvatarPreview.setImageBitmap(loadedMainBitmap)
                }
                else -> {
                    binding.ivAvatarPreview.setImageResource(R.drawable.pet_base)
                }
            }

            // Per-state thumbs
            slotHolders.values.forEach { holder ->
                val bmp = loadedSlotThumbs[holder.state]
                if (bmp != null) {
                    previewBitmaps.add(bmp)
                    holder.ivThumb.setImageBitmap(bmp)
                } else {
                    holder.ivThumb.setImageResource(holder.defaultDrawableRes)
                }
            }
        }
    }

    private fun computeEffectiveSaveConfig(): CustomAvatarConfig {
        val validSingle = draftConfig.singleMedia?.takeIf { File(it.filePath).exists() }
        val validSlots = draftConfig.stateSlots.filterValues { File(it.filePath).exists() }
        val effectiveMode = when (draftConfig.mode) {
            CustomAvatarMode.SINGLE_MEDIA -> if (validSingle != null) CustomAvatarMode.SINGLE_MEDIA else CustomAvatarMode.DEFAULT
            CustomAvatarMode.PER_STATE -> if (validSlots.isNotEmpty()) CustomAvatarMode.PER_STATE else CustomAvatarMode.DEFAULT
            CustomAvatarMode.DEFAULT -> CustomAvatarMode.DEFAULT
        }
        return CustomAvatarConfig(
            mode = effectiveMode,
            removeWhiteBackground = draftConfig.removeWhiteBackground,
            singleMedia = validSingle,
            stateSlots = validSlots
        )
    }

    private fun saveAndApplyAvatar() {
        val toSave = computeEffectiveSaveConfig()
        didSaveOrReset = true
        PetRepository.saveCustomAvatarConfig(this, toSave)
        val keepPaths = collectReferencedPaths(toSave)
        lifecycleScope.launch(Dispatchers.IO) {
            CustomAvatarHelper.cleanupUnusedFiles(this@CustomAvatarActivity, keepPaths)
        }
        Toast.makeText(this, "自定义形象已保存并立即生效 ✨", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun resetToDefaultAvatar() {
        didSaveOrReset = true
        draftConfig = CustomAvatarConfig(mode = CustomAvatarMode.SINGLE_MEDIA)
        PetRepository.resetCustomAvatarConfig(this)
        lifecycleScope.launch(Dispatchers.IO) {
            CustomAvatarHelper.clearAllCustomFiles(this@CustomAvatarActivity)
        }
        renderAllUi()
        Toast.makeText(this, "已恢复默认星宠形象并清理自定义缓存 ✨", Toast.LENGTH_SHORT).show()
    }

    private fun collectReferencedPaths(config: CustomAvatarConfig): Set<String> {
        val paths = mutableSetOf<String>()
        config.singleMedia?.filePath?.let { paths.add(it) }
        config.stateSlots.values.forEach { paths.add(it.filePath) }
        return paths
    }

    private fun recyclePreviewResources() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (activePreviewDrawable as? AnimatedImageDrawable)?.stop()
        }
        activePreviewDrawable = null
        binding.ivAvatarPreview.setImageDrawable(null)
        slotHolders.values.forEach { it.ivThumb.setImageDrawable(null) }
        previewBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        previewBitmaps.clear()
    }
}
