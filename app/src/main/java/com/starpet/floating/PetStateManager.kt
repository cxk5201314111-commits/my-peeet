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
    val imagePath: String? = null,
    val questionPreview: String? = null,
    val modelLabel: String? = null,
    val isFavorited: Boolean = false,
    val id: Long = System.nanoTime()
)

/**
 * In-process singleton state hub shared across MainActivity, PetService,
 * MemoPopupActivity, AiChatPopupActivity, and FocusTimerDialogActivity.
 */
object PetStateManager {

    private val _state = MutableStateFlow(PetState.IDLE)
    val state: StateFlow<PetState> = _state.asStateFlow()

    private val _isPetRunning = MutableStateFlow(false)
    val isPetRunning: StateFlow<Boolean> = _isPetRunning.asStateFlow()

    private val _isPetHiddenByUser = MutableStateFlow(false)
    val isPetHiddenByUser: StateFlow<Boolean> = _isPetHiddenByUser.asStateFlow()

    private val _isCompanionWorkMode = MutableStateFlow(false)
    val isCompanionWorkMode: StateFlow<Boolean> = _isCompanionWorkMode.asStateFlow()

    private val _focusTimerRemainingSec = MutableStateFlow(0)
    val focusTimerRemainingSec: StateFlow<Int> = _focusTimerRemainingSec.asStateFlow()

    private val _focusTimerTotalSec = MutableStateFlow(0)
    val focusTimerTotalSec: StateFlow<Int> = _focusTimerTotalSec.asStateFlow()

    private val _bubbleEvent = MutableStateFlow<BubbleEvent?>(null)
    val bubbleEvent: StateFlow<BubbleEvent?> = _bubbleEvent.asStateFlow()

    private val _memoVersion = MutableStateFlow(0L)
    val memoVersion: StateFlow<Long> = _memoVersion.asStateFlow()

    private val _favoritesVersion = MutableStateFlow(0L)
    val favoritesVersion: StateFlow<Long> = _favoritesVersion.asStateFlow()

    private val _profilesVersion = MutableStateFlow(0L)
    val profilesVersion: StateFlow<Long> = _profilesVersion.asStateFlow()

    private val _appearanceVersion = MutableStateFlow(0L)
    val appearanceVersion: StateFlow<Long> = _appearanceVersion.asStateFlow()

    private val _avatarVersion = MutableStateFlow(0L)
    val avatarVersion: StateFlow<Long> = _avatarVersion.asStateFlow()

    // Keep recent conversation messages in memory across popup opens until cleared
    private val _chatHistory = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatHistory: StateFlow<List<ChatMessage>> = _chatHistory.asStateFlow()

    fun isFocusTimerActive(): Boolean = _focusTimerRemainingSec.value > 0

    fun setState(newState: PetState) {
        _state.value = newState
    }

    fun setPetRunning(running: Boolean) {
        _isPetRunning.value = running
        if (!running) {
            _isPetHiddenByUser.value = false
            _focusTimerRemainingSec.value = 0
            _focusTimerTotalSec.value = 0
        }
    }

    fun setPetHiddenByUser(hidden: Boolean) {
        _isPetHiddenByUser.value = hidden
    }

    fun setCompanionWorkMode(enabled: Boolean) {
        _isCompanionWorkMode.value = enabled
        val cur = _state.value
        if (enabled && cur == PetState.IDLE) {
            _state.value = PetState.WORK
        } else if (!enabled && cur == PetState.WORK && !isFocusTimerActive()) {
            _state.value = PetState.IDLE
        }
    }

    fun updateFocusTimer(remainingSec: Int, totalSec: Int = _focusTimerTotalSec.value) {
        _focusTimerTotalSec.value = if (remainingSec > 0) totalSec else 0
        _focusTimerRemainingSec.value = remainingSec.coerceAtLeast(0)
    }

    fun restoreDefaultState() {
        _state.value = if (_isCompanionWorkMode.value || isFocusTimerActive()) {
            PetState.WORK
        } else {
            PetState.IDLE
        }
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
        showBubble(bubbleText, 2800L)
    }

    fun notifyMemosChanged() {
        _memoVersion.value = _memoVersion.value + 1L
    }

    fun notifyFavoritesChanged() {
        _favoritesVersion.value = _favoritesVersion.value + 1L
    }

    fun notifyProfilesChanged() {
        _profilesVersion.value = _profilesVersion.value + 1L
    }

    fun notifyAppearanceChanged() {
        _appearanceVersion.value = _appearanceVersion.value + 1L
    }

    fun notifyAvatarChanged() {
        _avatarVersion.value = _avatarVersion.value + 1L
    }

    fun updateChatHistory(messages: List<ChatMessage>) {
        _chatHistory.value = messages
    }

    fun clearChatHistory() {
        _chatHistory.value = emptyList()
    }
}
