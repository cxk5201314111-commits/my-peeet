package com.starpet.floating

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PetState {
    IDLE,
    WAKE,
    WORK,
    GENERATING,
    DONE
}

data class BubbleEvent(
    val text: String,
    val durationMs: Long = 2500L,
    val id: Long = System.nanoTime()
)

data class ChatMessage(
    val role: String, // "user", "assistant", or "error"
    val content: String,
    val isPending: Boolean = false,
    val id: Long = System.nanoTime()
)

/**
 * In-process singleton state hub shared across MainActivity, PetService,
 * MemoPopupActivity, and AiChatPopupActivity.
 */
object PetStateManager {

    private val _state = MutableStateFlow(PetState.IDLE)
    val state: StateFlow<PetState> = _state.asStateFlow()

    private val _isPetRunning = MutableStateFlow(false)
    val isPetRunning: StateFlow<Boolean> = _isPetRunning.asStateFlow()

    private val _isCompanionWorkMode = MutableStateFlow(false)
    val isCompanionWorkMode: StateFlow<Boolean> = _isCompanionWorkMode.asStateFlow()

    private val _bubbleEvent = MutableStateFlow<BubbleEvent?>(null)
    val bubbleEvent: StateFlow<BubbleEvent?> = _bubbleEvent.asStateFlow()

    private val _memoVersion = MutableStateFlow(0L)
    val memoVersion: StateFlow<Long> = _memoVersion.asStateFlow()

    // Keep recent conversation messages in memory across popup opens until cleared
    private val _chatHistory = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatHistory: StateFlow<List<ChatMessage>> = _chatHistory.asStateFlow()

    fun setState(newState: PetState) {
        _state.value = newState
    }

    fun setPetRunning(running: Boolean) {
        _isPetRunning.value = running
    }

    fun setCompanionWorkMode(enabled: Boolean) {
        _isCompanionWorkMode.value = enabled
        val cur = _state.value
        if (enabled && cur == PetState.IDLE) {
            _state.value = PetState.WORK
        } else if (!enabled && cur == PetState.WORK) {
            _state.value = PetState.IDLE
        }
    }

    fun restoreDefaultState() {
        _state.value = if (_isCompanionWorkMode.value) PetState.WORK else PetState.IDLE
    }

    fun showBubble(text: String, durationMs: Long = 2500L) {
        if (text.isBlank()) return
        _bubbleEvent.value = BubbleEvent(text = text, durationMs = durationMs)
    }

    fun clearBubbleEvent(eventId: Long) {
        if (_bubbleEvent.value?.id == eventId) {
            _bubbleEvent.value = null
        }
    }

    fun triggerDone(bubbleText: String = "搞定啦！") {
        _state.value = PetState.DONE
        showBubble(bubbleText, 2500L)
    }

    fun notifyMemosChanged() {
        _memoVersion.value = _memoVersion.value + 1L
    }

    fun updateChatHistory(messages: List<ChatMessage>) {
        _chatHistory.value = messages
    }

    fun clearChatHistory() {
        _chatHistory.value = emptyList()
    }
}
