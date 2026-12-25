package com.starpet.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.starpet.floating.databinding.ActivityAiChatPopupBinding
import com.starpet.floating.databinding.ItemChatMessageBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AiChatPopupActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IMAGE_PATH = "extra_chat_image_path"
        const val EXTRA_AUTO_PROMPT = "extra_chat_auto_prompt"
        const val EXTRA_AUTO_SEND = "extra_chat_auto_send"
    }

    private lateinit var binding: ActivityAiChatPopupBinding
    private lateinit var chatAdapter: ChatAdapter
    private val messages = mutableListOf<ChatMessage>()
    private var activeRequestJob: Job? = null
    private var activeProfile: ApiProfile? = null
    private var pendingImagePath: String? = null

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            handlePickedImageUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiChatPopupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (PetStateManager.isPetRunning.value && PetStateManager.state.value != PetState.GENERATING) {
            PetStateManager.setState(PetState.WORK)
        }

        activeProfile = PetRepository.getDefaultChatProfile(this)
        updateProfileDropdownLabel()

        binding.chatOverlayRoot.setOnClickListener { finish() }
        binding.chatDialogCard.setOnClickListener { /* consume click */ }
        binding.btnCloseChat.setOnClickListener { finish() }

        binding.tvProfileDropdown.setOnClickListener { anchor ->
            showProfileSwitcherMenu(anchor)
        }

        binding.btnPickImage.setOnClickListener {
            if (activeRequestJob?.isActive == true) {
                Toast.makeText(this, "当前正在生成回复，请稍候或先取消", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            pickImageLauncher.launch("image/*")
        }

        binding.btnRemovePendingImage.setOnClickListener {
            clearPendingImage()
        }

        chatAdapter = ChatAdapter(
            onCopyReply = { textToCopy ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ai_reply", textToCopy))
                Toast.makeText(this, "已复制回复内容", Toast.LENGTH_SHORT).show()
            },
            onFavoriteReply = { msg ->
                favoriteAssistantMessage(msg)
            }
        )
        binding.rvChatMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvChatMessages.adapter = chatAdapter

        messages.addAll(PetStateManager.chatHistory.value.filterNot { it.isPending })
        renderMessages()

        binding.btnClearChat.setOnClickListener {
            cancelActiveRequest(markCancelled = false)
            messages.clear()
            PetStateManager.clearChatHistory()
            clearPendingImage()
            renderMessages()
            Toast.makeText(this, "对话已清空", Toast.LENGTH_SHORT).show()
        }

        binding.btnSendChat.setOnClickListener {
            if (activeRequestJob?.isActive == true) {
                cancelActiveRequest(markCancelled = true)
            } else {
                sendCurrentInput()
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Refresh active profile in case user edited profiles in MainActivity
        val latest = PetRepository.getProfileById(this, activeProfile?.id)
            ?: PetRepository.getDefaultChatProfile(this)
        activeProfile = latest
        updateProfileDropdownLabel()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeRequestJob?.isActive == true) {
            activeRequestJob?.cancel()
            activeRequestJob = null
            PetStateManager.restoreDefaultState()
        } else if (PetStateManager.state.value == PetState.WORK) {
            PetStateManager.restoreDefaultState()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val imagePath = intent.getStringExtra(EXTRA_IMAGE_PATH)
        val autoPrompt = intent.getStringExtra(EXTRA_AUTO_PROMPT)
        val autoSend = intent.getBooleanExtra(EXTRA_AUTO_SEND, false)

        // Clear consumed extras so rotation or re-delivery does not re-trigger
        intent.removeExtra(EXTRA_IMAGE_PATH)
        intent.removeExtra(EXTRA_AUTO_PROMPT)
        intent.removeExtra(EXTRA_AUTO_SEND)

        if (!imagePath.isNullOrBlank()) {
            setPendingImage(imagePath)
            val visionProfile = PetRepository.getDefaultVisionProfile(this)
            if (visionProfile != null) {
                activeProfile = visionProfile
                updateProfileDropdownLabel()
            }
        }

        if (!autoPrompt.isNullOrBlank()) {
            binding.etChatInput.setText(autoPrompt)
            binding.etChatInput.setSelection(autoPrompt.length)
        }

        if (autoSend && (!imagePath.isNullOrBlank() || !autoPrompt.isNullOrBlank())) {
            binding.etChatInput.post {
                sendCurrentInput()
            }
        }
    }

    private fun handlePickedImageUri(uri: Uri) {
        Toast.makeText(this, "正在处理图片...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                ImageUtils.copyUriToCompressedCacheJpeg(this@AiChatPopupActivity, uri, maxSidePx = 1280, quality = 80)
            }
            if (savedFile == null) {
                Toast.makeText(this@AiChatPopupActivity, "读取所选图片失败，请换一张重试", Toast.LENGTH_SHORT).show()
                return@launch
            }
            setPendingImage(savedFile.absolutePath)
            val visionProfile = PetRepository.getDefaultVisionProfile(this@AiChatPopupActivity)
            if (visionProfile != null) {
                activeProfile = visionProfile
                updateProfileDropdownLabel()
            } else {
                showMissingVisionProfileDialog()
            }
        }
    }

    private fun setPendingImage(path: String) {
        pendingImagePath = path
        binding.layoutPendingImage.visibility = View.VISIBLE
        val thumb = ImageUtils.decodeSampledBitmapFromFile(path, maxSidePx = 220)
        if (thumb != null) {
            binding.ivPendingPreview.setImageBitmap(thumb)
        }
    }

    private fun clearPendingImage() {
        pendingImagePath = null
        binding.ivPendingPreview.setImageDrawable(null)
        binding.layoutPendingImage.visibility = View.GONE
    }

    private fun showProfileSwitcherMenu(anchor: View) {
        val profiles = PetRepository.getApiProfiles(this)
        if (profiles.isEmpty()) {
            Toast.makeText(this, "接口库为空，请先去主界面新增档案", Toast.LENGTH_SHORT).show()
            return
        }
        val chatDefaultId = PetRepository.getDefaultChatProfileId(this)
        val visionDefaultId = PetRepository.getDefaultVisionProfileId(this)

        val menu = PopupMenu(this, anchor)
        profiles.forEachIndexed { idx, p ->
            val tags = buildList {
                if (p.id == chatDefaultId) add("日常")
                if (p.id == visionDefaultId && p.supportsVision) add("看图默认")
                else if (p.supportsVision) add("看图")
            }
            val suffix = if (tags.isNotEmpty()) " [${tags.joinToString("/")}]" else ""
            val title = "${p.name} · ${p.model}$suffix"
            menu.menu.add(0, idx, idx, title)
        }
        menu.setOnMenuItemClickListener { item ->
            val chosen = profiles.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
            activeProfile = chosen
            updateProfileDropdownLabel()
            Toast.makeText(this, "已切换为：${chosen.name}", Toast.LENGTH_SHORT).show()
            true
        }
        menu.show()
    }

    private fun updateProfileDropdownLabel() {
        val p = activeProfile
        if (p == null) {
            binding.tvProfileDropdown.text = "未配置接口档案 ▾"
            return
        }
        val visionTag = if (p.supportsVision) " [看图]" else ""
        binding.tvProfileDropdown.text = "${p.name} · ${p.model}$visionTag ▾"
    }

    private fun showMissingVisionProfileDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("未指定支持看图的 AI 接口")
            .setMessage(
                "发图/截屏解题需要支持多模态（看图）的模型，以免发给纯文本模型报错 400。\n\n" +
                    "请前往主界面「接口库」，新增或编辑支持看图的档案（例如混元 Hy4.1 flash 或 Google AI Studio），勾选「支持看图/多模态」并设为「看图解题默认档案」。"
            )
            .setPositiveButton("去接口库设置") { _, _ ->
                startActivity(Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_PROFILES)
                })
                finish()
            }
            .setNegativeButton("暂不设置", null)
            .show()
    }

    private fun sendCurrentInput() {
        val attachedImage = pendingImagePath
        val rawText = binding.etChatInput.text?.toString().orEmpty().trim()
        val text = if (rawText.isEmpty() && !attachedImage.isNullOrBlank()) {
            PetRepository.loadAppearanceConfig(this).solvePrompt
        } else {
            rawText
        }

        if (text.isEmpty() && attachedImage.isNullOrBlank()) {
            Toast.makeText(this, "请输入你想问星宠的内容，或点左侧「选图」", Toast.LENGTH_SHORT).show()
            return
        }

        // Smart routing: image messages MUST use a vision-capable profile
        val profileToUse: ApiProfile? = if (!attachedImage.isNullOrBlank()) {
            val current = activeProfile
            if (current != null && current.supportsVision) {
                current
            } else {
                val visionDefault = PetRepository.getDefaultVisionProfile(this)
                if (visionDefault == null) {
                    showMissingVisionProfileDialog()
                    return
                }
                activeProfile = visionDefault
                updateProfileDropdownLabel()
                visionDefault
            }
        } else {
            activeProfile ?: PetRepository.getDefaultChatProfile(this).also {
                activeProfile = it
                updateProfileDropdownLabel()
            }
        }

        if (profileToUse == null) {
            Toast.makeText(this, "请先在主界面「接口库」添加并配置 AI 档案", Toast.LENGTH_LONG).show()
            return
        }
        if (profileToUse.apiKey.isBlank()) {
            Toast.makeText(this, "当前档案「${profileToUse.name}」未填写 API Key", Toast.LENGTH_LONG).show()
            messages.add(
                ChatMessage(
                    role = "error",
                    content = "档案「${profileToUse.name}」尚未填写 API Key，请返回主界面「接口库」填写并保存。"
                )
            )
            renderMessages()
            return
        }

        binding.etChatInput.setText("")
        clearPendingImage()

        val userMsg = ChatMessage(
            role = "user",
            content = text,
            imagePath = attachedImage
        )
        val pendingMsg = ChatMessage(
            role = "assistant",
            content = if (!attachedImage.isNullOrBlank()) "正在看图解题中..." else "思考中...",
            isPending = true,
            questionPreview = text,
            modelLabel = "${profileToUse.name} (${profileToUse.model})"
        )
        messages.add(userMsg)
        messages.add(pendingMsg)
        renderMessages()

        val historySnapshot = messages
            .filter { !it.isPending && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)

        setLoadingState(true)
        if (PetStateManager.isPetRunning.value) {
            PetStateManager.setState(PetState.GENERATING)
            PetStateManager.showBubble(
                if (!attachedImage.isNullOrBlank()) "正在认真看图解题..." else "思考中...",
                15000L
            )
        }

        activeRequestJob = lifecycleScope.launch {
            try {
                val result = AiClient.chatCompletion(profileToUse, historySnapshot)
                replacePendingMessage(
                    pendingId = pendingMsg.id,
                    replacement = when (result) {
                        is AiResult.Success -> ChatMessage(
                            role = "assistant",
                            content = result.reply,
                            questionPreview = if (!attachedImage.isNullOrBlank()) "[看图] $text" else text,
                            modelLabel = "${profileToUse.name} (${profileToUse.model})"
                        )
                        is AiResult.Error -> ChatMessage(
                            role = "error",
                            content = "请求失败：${result.message}"
                        )
                    }
                )
                persistCleanHistory()
                setLoadingState(false)

                when (result) {
                    is AiResult.Success -> {
                        if (PetStateManager.isPetRunning.value) {
                            PetStateManager.triggerDone("搞定啦！")
                        }
                    }

                    is AiResult.Error -> {
                        if (PetStateManager.isPetRunning.value) {
                            PetStateManager.restoreDefaultState()
                            PetStateManager.showBubble("出错啦，点开看看原因吧", 2500L)
                        }
                        Toast.makeText(this@AiChatPopupActivity, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (_: CancellationException) {
                replacePendingMessage(
                    pendingId = pendingMsg.id,
                    replacement = ChatMessage(role = "error", content = "请求已取消")
                )
                persistCleanHistory()
                setLoadingState(false)
                if (PetStateManager.isPetRunning.value) {
                    PetStateManager.restoreDefaultState()
                }
            }
        }
    }

    private fun favoriteAssistantMessage(msg: ChatMessage) {
        if (msg.isFavorited) {
            Toast.makeText(this, "这条回复已经收藏过啦", Toast.LENGTH_SHORT).show()
            return
        }
        val summary = msg.questionPreview?.takeIf { it.isNotBlank() } ?: run {
            val idx = messages.indexOfFirst { it.id == msg.id }
            messages.take(idx.coerceAtLeast(0)).lastOrNull { it.role == "user" }?.content ?: "AI 问答收藏"
        }
        val modelLabel = msg.modelLabel ?: activeProfile?.let { "${it.name} (${it.model})" }.orEmpty()
        PetRepository.addFavorite(this, summary, msg.content, modelLabel)

        val idx = messages.indexOfFirst { it.id == msg.id }
        if (idx >= 0) {
            messages[idx] = messages[idx].copy(isFavorited = true)
            persistCleanHistory()
            renderMessages()
        }
        Toast.makeText(this, "已收藏到「错题与收藏本」⭐", Toast.LENGTH_SHORT).show()
    }

    private fun cancelActiveRequest(markCancelled: Boolean) {
        val job = activeRequestJob
        activeRequestJob = null
        if (job?.isActive == true) {
            job.cancel()
            if (!markCancelled) {
                messages.removeAll { it.isPending }
                setLoadingState(false)
                if (PetStateManager.isPetRunning.value) {
                    PetStateManager.restoreDefaultState()
                }
            }
        }
    }

    private fun replacePendingMessage(pendingId: Long, replacement: ChatMessage) {
        val idx = messages.indexOfFirst { it.id == pendingId }
        if (idx >= 0) {
            messages[idx] = replacement
        } else {
            messages.add(replacement)
        }
        renderMessages()
    }

    private fun persistCleanHistory() {
        val persisted = messages
            .filter { !it.isPending && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)
        PetStateManager.updateChatHistory(persisted)
    }

    private fun setLoadingState(loading: Boolean) {
        binding.btnSendChat.text = if (loading) "取消" else "发送"
        binding.etChatInput.isEnabled = !loading
        binding.btnPickImage.isEnabled = !loading
    }

    private fun renderMessages() {
        chatAdapter.submitList(messages.toList())
        val empty = messages.isEmpty()
        binding.tvChatEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvChatMessages.visibility = if (empty) View.GONE else View.VISIBLE
        if (!empty) {
            binding.rvChatMessages.scrollToPosition(messages.size - 1)
        }
    }

    private class ChatAdapter(
        private val onCopyReply: (String) -> Unit,
        private val onFavoriteReply: (ChatMessage) -> Unit
    ) : RecyclerView.Adapter<ChatAdapter.ChatViewHolder>() {

        private val data = mutableListOf<ChatMessage>()

        fun submitList(items: List<ChatMessage>) {
            data.clear()
            data.addAll(items)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
            val binding = ItemChatMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ChatViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
            holder.bind(data[position])
        }

        override fun getItemCount(): Int = data.size

        inner class ChatViewHolder(
            private val binding: ItemChatMessageBinding
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(msg: ChatMessage) {
                val ctx = binding.root.context
                if (msg.role == "user") {
                    binding.layoutUserMsg.visibility = View.VISIBLE
                    binding.layoutAiMsg.visibility = View.GONE
                    binding.tvUserMsg.text = msg.content

                    val imgPath = msg.imagePath
                    if (!imgPath.isNullOrBlank()) {
                        val thumb = ImageUtils.decodeSampledBitmapFromFile(imgPath, maxSidePx = 360)
                        if (thumb != null) {
                            binding.ivUserImage.setImageBitmap(thumb)
                            binding.ivUserImage.visibility = View.VISIBLE
                        } else {
                            binding.ivUserImage.setImageDrawable(null)
                            binding.ivUserImage.visibility = View.GONE
                        }
                    } else {
                        binding.ivUserImage.setImageDrawable(null)
                        binding.ivUserImage.visibility = View.GONE
                    }
                } else {
                    binding.layoutUserMsg.visibility = View.GONE
                    binding.layoutAiMsg.visibility = View.VISIBLE
                    binding.tvAiMsg.text = msg.content

                    if (msg.role == "error") {
                        binding.cardAiBubble.setBackgroundResource(R.drawable.bg_chat_error)
                        binding.tvAiMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_error))
                        binding.layoutAiActions.visibility = View.GONE
                    } else {
                        binding.cardAiBubble.setBackgroundResource(R.drawable.bg_chat_ai)
                        binding.tvAiMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                        binding.layoutAiActions.visibility = if (msg.isPending) View.GONE else View.VISIBLE
                        binding.btnCopyAiReply.setOnClickListener { onCopyReply(msg.content) }
                        binding.btnFavoriteAiReply.text = if (msg.isFavorited) "★ 已收藏" else "☆ 收藏"
                        binding.btnFavoriteAiReply.setOnClickListener { onFavoriteReply(msg) }
                    }
                }
            }
        }
    }
}
