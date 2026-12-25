package com.starpet.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.starpet.floating.databinding.ActivityAiChatPopupBinding
import com.starpet.floating.databinding.ItemChatMessageBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class AiChatPopupActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiChatPopupBinding
    private lateinit var chatAdapter: ChatAdapter
    private val messages = mutableListOf<ChatMessage>()
    private var activeRequestJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiChatPopupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (PetStateManager.isPetRunning.value && PetStateManager.state.value != PetState.GENERATING) {
            PetStateManager.setState(PetState.WORK)
        }

        val config = PetRepository.loadAiConfig(this)
        binding.tvModelBadge.text = "${config.preset.label} · ${config.model}"

        // Click outside the dialog card to dismiss
        binding.chatOverlayRoot.setOnClickListener { finish() }
        binding.chatDialogCard.setOnClickListener { /* consume click */ }
        binding.btnCloseChat.setOnClickListener { finish() }

        chatAdapter = ChatAdapter { textToCopy ->
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ai_reply", textToCopy))
            Toast.makeText(this, "已复制回复内容", Toast.LENGTH_SHORT).show()
        }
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
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeRequestJob?.isActive == true) {
            activeRequestJob?.cancel()
            activeRequestJob = null
            PetStateManager.setState(PetState.IDLE)
        } else if (PetStateManager.state.value == PetState.WORK) {
            PetStateManager.restoreDefaultState()
        }
    }

    private fun sendCurrentInput() {
        val text = binding.etChatInput.text?.toString().orEmpty().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "请输入你想问星宠的内容", Toast.LENGTH_SHORT).show()
            return
        }

        val config = PetRepository.loadAiConfig(this)
        binding.tvModelBadge.text = "${config.preset.label} · ${config.model}"
        if (config.apiKey.isBlank()) {
            Toast.makeText(this, "请先在主界面填写 API Key 并保存配置", Toast.LENGTH_LONG).show()
            messages.add(ChatMessage(role = "error", content = "未配置 API Key，请返回「星宠桌宠」主界面填写后再试。"))
            renderMessages()
            return
        }

        binding.etChatInput.setText("")

        val userMsg = ChatMessage(role = "user", content = text)
        val pendingMsg = ChatMessage(role = "assistant", content = "思考中...", isPending = true)
        messages.add(userMsg)
        messages.add(pendingMsg)
        renderMessages()

        // Snapshot up to recent 6 rounds (12 valid user/assistant messages)
        val historySnapshot = messages
            .filter { !it.isPending && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)

        setLoadingState(true)
        if (PetStateManager.isPetRunning.value) {
            PetStateManager.setState(PetState.GENERATING)
            PetStateManager.showBubble("思考中...", 15000L)
        }

        activeRequestJob = lifecycleScope.launch {
            try {
                val result = AiClient.chatCompletion(config, historySnapshot)
                replacePendingMessage(
                    pendingId = pendingMsg.id,
                    replacement = when (result) {
                        is AiResult.Success -> ChatMessage(role = "assistant", content = result.reply)
                        is AiResult.Error -> ChatMessage(role = "error", content = "请求失败：${result.message}")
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
                            PetStateManager.setState(PetState.IDLE)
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
                    PetStateManager.setState(PetState.IDLE)
                }
            }
        }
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
                    PetStateManager.setState(PetState.IDLE)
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
        private val onCopyReply: (String) -> Unit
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
                } else {
                    binding.layoutUserMsg.visibility = View.GONE
                    binding.layoutAiMsg.visibility = View.VISIBLE
                    binding.tvAiMsg.text = msg.content

                    if (msg.role == "error") {
                        binding.cardAiBubble.setBackgroundResource(R.drawable.bg_chat_error)
                        binding.tvAiMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_error))
                        binding.btnCopyAiReply.visibility = View.GONE
                    } else {
                        binding.cardAiBubble.setBackgroundResource(R.drawable.bg_chat_ai)
                        binding.tvAiMsg.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                        binding.btnCopyAiReply.visibility = if (msg.isPending) View.GONE else View.VISIBLE
                        binding.btnCopyAiReply.setOnClickListener { onCopyReply(msg.content) }
                    }
                }
            }
        }
    }
}
