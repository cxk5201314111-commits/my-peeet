package com.starpet.floating

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.starpet.floating.databinding.ItemFavoriteBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FavoriteAdapter(
    private val onViewFull: (FavoriteItem) -> Unit,
    private val onCopy: (FavoriteItem) -> Unit,
    private val onDelete: (FavoriteItem) -> Unit
) : RecyclerView.Adapter<FavoriteAdapter.FavViewHolder>() {

    private val items = mutableListOf<FavoriteItem>()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun submitList(newItems: List<FavoriteItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavViewHolder {
        val binding = ItemFavoriteBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return FavViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FavViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class FavViewHolder(
        private val binding: ItemFavoriteBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: FavoriteItem) {
            binding.tvFavQuestion.text = item.questionSummary
            binding.tvFavAnswer.text = item.answerContent
            val timeStr = timeFormat.format(Date(item.createdAt))
            binding.tvFavMeta.text = if (item.modelName.isNotBlank()) {
                "$timeStr · ${item.modelName}"
            } else {
                timeStr
            }
            binding.root.setOnClickListener { onViewFull(item) }
            binding.btnFavView.setOnClickListener { onViewFull(item) }
            binding.btnFavCopy.setOnClickListener { onCopy(item) }
            binding.btnFavDelete.setOnClickListener { onDelete(item) }
        }
    }
}
