package com.starpet.floating

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.starpet.floating.databinding.ItemApiProfileBinding

class ApiProfileAdapter(
    private val onEdit: (ApiProfile) -> Unit,
    private val onDuplicate: (ApiProfile) -> Unit,
    private val onDelete: (ApiProfile) -> Unit,
    private val onSetChatDefault: (ApiProfile) -> Unit,
    private val onSetVisionDefault: (ApiProfile) -> Unit,
    private val onTest: (ApiProfile) -> Unit
) : RecyclerView.Adapter<ApiProfileAdapter.ProfileViewHolder>() {

    private val items = mutableListOf<ApiProfile>()
    private var defaultChatId: String? = null
    private var defaultVisionId: String? = null

    fun submitData(
        profiles: List<ApiProfile>,
        chatDefaultId: String?,
        visionDefaultId: String?
    ) {
        items.clear()
        items.addAll(profiles)
        defaultChatId = chatDefaultId
        defaultVisionId = visionDefaultId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProfileViewHolder {
        val binding = ItemApiProfileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ProfileViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ProfileViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ProfileViewHolder(
        private val binding: ItemApiProfileBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(profile: ApiProfile) {
            val isChatDefault = profile.id == defaultChatId
            val isVisionDefault = profile.id == defaultVisionId && profile.supportsVision

            binding.tvProfileName.text = profile.name
            binding.tvTagVision.text = if (profile.supportsVision) "多模态看图" else "纯文本"
            binding.tvTagDefaultChat.visibility = if (isChatDefault) View.VISIBLE else View.GONE
            binding.tvTagDefaultVision.visibility = if (isVisionDefault) View.VISIBLE else View.GONE

            val keyStatus = if (profile.apiKey.isNotBlank()) "Key 已填写" else "Key 未填写"
            val hostPreview = profile.baseUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .ifBlank { "未填写 URL" }
            binding.tvProfileMeta.text = "模型：${profile.model.ifBlank { "未填写" }} · $keyStatus\n地址：$hostPreview"

            binding.btnSetChatDefault.isEnabled = !isChatDefault
            binding.btnSetChatDefault.text = if (isChatDefault) "当前日常" else "设为日常"
            binding.btnSetChatDefault.setOnClickListener { onSetChatDefault(profile) }

            binding.btnSetVisionDefault.isEnabled = !isVisionDefault
            binding.btnSetVisionDefault.text = when {
                isVisionDefault -> "当前看图"
                profile.supportsVision -> "设为看图"
                else -> "纯文本"
            }
            binding.btnSetVisionDefault.setOnClickListener { onSetVisionDefault(profile) }

            binding.btnTestProfile.setOnClickListener { onTest(profile) }
            binding.btnEditProfile.setOnClickListener { onEdit(profile) }
            binding.btnDuplicateProfile.setOnClickListener { onDuplicate(profile) }
            binding.btnDeleteProfile.setOnClickListener { onDelete(profile) }
        }
    }
}
