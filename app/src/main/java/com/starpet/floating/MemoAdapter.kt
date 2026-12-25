package com.starpet.floating

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.starpet.floating.databinding.ItemMemoBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MemoAdapter(
    private val onCopy: (MemoItem) -> Unit,
    private val onDelete: (MemoItem) -> Unit
) : RecyclerView.Adapter<MemoAdapter.MemoViewHolder>() {

    private val items = mutableListOf<MemoItem>()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun submitList(newItems: List<MemoItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MemoViewHolder {
        val binding = ItemMemoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MemoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MemoViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class MemoViewHolder(
        private val binding: ItemMemoBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: MemoItem) {
            binding.tvMemoContent.text = item.content
            binding.tvMemoTime.text = timeFormat.format(Date(item.createdAt))
            binding.btnCopyMemo.setOnClickListener { onCopy(item) }
            binding.btnDeleteMemo.setOnClickListener { onDelete(item) }
        }
    }
}
