package com.starpet.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.starpet.floating.databinding.ActivityMemoPopupBinding

class MemoPopupActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMemoPopupBinding
    private lateinit var memoAdapter: MemoAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMemoPopupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (PetStateManager.isPetRunning.value) {
            PetStateManager.setState(PetState.WORK)
        }

        // Click outside the dialog card to dismiss
        binding.memoOverlayRoot.setOnClickListener { finish() }
        binding.memoDialogCard.setOnClickListener { /* consume click */ }
        binding.btnCloseMemoPopup.setOnClickListener { finish() }

        setupQuickPhrases()
        setupRecentMemos()

        binding.btnSaveMemo.setOnClickListener {
            val text = binding.etMemoInput.text?.toString().orEmpty().trim()
            if (text.isEmpty()) {
                Toast.makeText(this, "请先写点什么再保存哦", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            PetRepository.addMemo(this, text)
            binding.etMemoInput.setText("")
            refreshMemos()
            if (PetStateManager.isPetRunning.value) {
                PetStateManager.triggerDone("闪念记好啦！")
            }
            Toast.makeText(this, "已保存到闪念笔记 ✨", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (PetStateManager.state.value == PetState.WORK) {
            PetStateManager.restoreDefaultState()
        }
    }

    private fun setupQuickPhrases() {
        binding.chipGroupQuickPhrases.removeAllViews()
        val phrases = PetRepository.getQuickPhrases(this)
        phrases.forEach { phrase ->
            val chip = Chip(this).apply {
                text = phrase
                isCheckable = false
                setOnClickListener {
                    copyToClipboard("quick_phrase", phrase)
                    Toast.makeText(this@MemoPopupActivity, "已复制：$phrase", Toast.LENGTH_SHORT).show()
                }
                setOnLongClickListener {
                    val existing = binding.etMemoInput.text?.toString().orEmpty()
                    val next = if (existing.isBlank()) phrase else "$existing $phrase"
                    binding.etMemoInput.setText(next)
                    binding.etMemoInput.setSelection(next.length)
                    true
                }
            }
            binding.chipGroupQuickPhrases.addView(chip)
        }
    }

    private fun setupRecentMemos() {
        memoAdapter = MemoAdapter(
            onCopy = { memo ->
                copyToClipboard("memo", memo.content)
                Toast.makeText(this, "已复制闪念", Toast.LENGTH_SHORT).show()
            },
            onDelete = { memo ->
                PetRepository.deleteMemo(this, memo.id)
                refreshMemos()
            }
        )
        binding.rvRecentMemos.layoutManager = LinearLayoutManager(this)
        binding.rvRecentMemos.adapter = memoAdapter
        refreshMemos()
    }

    private fun refreshMemos() {
        val recent = PetRepository.getMemos(this).take(10)
        memoAdapter.submitList(recent)
        binding.tvRecentMemoTitle.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        binding.rvRecentMemos.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
