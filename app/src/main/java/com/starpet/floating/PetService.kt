package com.starpet.floating

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

class PetService : Service() {

    companion object {
        const val ACTION_STOP = "com.starpet.floating.ACTION_STOP_PET"
        private const val CHANNEL_ID = "starpet_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val FRAME_INTERVAL_MS = 140L
        private const val LONG_PRESS_MS = 500L
        private const val DOUBLE_TAP_WINDOW_MS = 260L
        private const val DONE_DURATION_MS = 2500L
        private const val TAP_WAKE_DURATION_MS = 2500L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private var ivPet: ImageView? = null
    private var tvBubble: TextView? = null
    private lateinit var layoutParams: WindowManager.LayoutParams

    private val idleFrames = intArrayOf(
        R.drawable.pet_idle_01,
        R.drawable.pet_idle_02,
        R.drawable.pet_idle_03,
        R.drawable.pet_idle_04,
        R.drawable.pet_idle_05,
        R.drawable.pet_idle_06
    )
    private val wakeFrames = intArrayOf(
        R.drawable.pet_wake_01,
        R.drawable.pet_wake_02,
        R.drawable.pet_wake_03,
        R.drawable.pet_wake_04,
        R.drawable.pet_wake_05,
        R.drawable.pet_wake_06
    )
    private val workFrames = intArrayOf(
        R.drawable.pet_work_01,
        R.drawable.pet_work_02,
        R.drawable.pet_work_03,
        R.drawable.pet_work_04,
        R.drawable.pet_work_05,
        R.drawable.pet_work_06
    )
    private val genFrames = intArrayOf(
        R.drawable.pet_gen_01,
        R.drawable.pet_gen_02,
        R.drawable.pet_gen_03,
        R.drawable.pet_gen_04,
        R.drawable.pet_gen_05,
        R.drawable.pet_gen_06
    )
    private val doneFrames = intArrayOf(
        R.drawable.pet_done_01,
        R.drawable.pet_done_02,
        R.drawable.pet_done_03,
        R.drawable.pet_done_04,
        R.drawable.pet_done_05,
        R.drawable.pet_done_06
    )

    private var currentState: PetState = PetState.IDLE
    private var currentFrameIndex = 0
    private var isDragging = false
    private var isTouchActive = false
    private var wanderAnimator: ValueAnimator? = null
    private var bubbleAppliedOffset = 0

    private val frameRunnable = object : Runnable {
        override fun run() {
            val frames = framesForState(currentState)
            if (frames.isNotEmpty()) {
                ivPet?.setImageResource(frames[currentFrameIndex % frames.size])
                currentFrameIndex = (currentFrameIndex + 1) % frames.size
            }
            mainHandler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    private val doneResetRunnable = Runnable {
        if (currentState == PetState.DONE) {
            PetStateManager.restoreDefaultState()
        }
    }

    private val tapWakeResetRunnable = Runnable {
        if (!isDragging && currentState == PetState.WAKE) {
            PetStateManager.restoreDefaultState()
        }
    }

    private val hideBubbleRunnable = Runnable {
        hideBubbleInternal()
    }

    private val wanderRunnable = object : Runnable {
        override fun run() {
            if (currentState == PetState.IDLE && !isDragging && !isTouchActive && floatingView != null) {
                performSmallWanderStep()
            }
            val nextDelay = Random.nextLong(3600L, 6200L)
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundSafely()

        val savedCompanion = PetRepository.loadCompanionWorkMode(this)
        PetStateManager.setCompanionWorkMode(savedCompanion)
        PetStateManager.setPetRunning(true)

        setupFloatingWindow()
        observeStateFlows()

        // Greet on summon with WAKE + short welcome bubble
        PetStateManager.setState(PetState.WAKE)
        PetStateManager.showBubble("星宠上线啦！长按我可以聊 AI 哦✨", 2500L)
        mainHandler.postDelayed(tapWakeResetRunnable, 2200L)

        mainHandler.post(frameRunnable)
        mainHandler.postDelayed(wanderRunnable, 4200L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        wanderAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        floatingView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        floatingView = null
        ivPet = null
        tvBubble = null
        PetStateManager.setPetRunning(false)
        PetStateManager.restoreDefaultState()
    }

    private fun startForegroundSafely() {
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openMainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val mainPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openMainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PetService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pet_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(mainPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.action_recall_pet), stopPendingIntent)
            .build()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun setupFloatingWindow() {
        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_pet, null)
        floatingView = view
        ivPet = view.findViewById(R.id.ivPet)
        tvBubble = view.findViewById(R.id.tvBubble)

        val dm = resources.displayMetrics
        val petSizePx = dpToPx(112)
        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels - petSizePx).coerceAtLeast(0)
            y = (dm.heightPixels * 0.42f).roundToInt()
        }

        setupTouchGestures(ivPet!!)
        windowManager.addView(view, layoutParams)
    }

    private fun observeStateFlows() {
        serviceScope.launch {
            PetStateManager.state.collectLatest { newState ->
                applyStateChange(newState)
            }
        }
        serviceScope.launch {
            PetStateManager.bubbleEvent.collectLatest { event ->
                if (event != null) {
                    showBubbleInternal(event.text, event.durationMs)
                    PetStateManager.clearBubbleEvent(event.id)
                }
            }
        }
    }

    private fun applyStateChange(newState: PetState) {
        if (currentState != newState) {
            currentState = newState
            currentFrameIndex = 0
        }
        mainHandler.removeCallbacks(doneResetRunnable)

        if (newState != PetState.IDLE) {
            wanderAnimator?.cancel()
            // Keep orientation upright when working, generating, or celebrating
            if (newState == PetState.WORK || newState == PetState.GENERATING || newState == PetState.DONE) {
                ivPet?.scaleX = 1f
            }
        }

        if (newState == PetState.DONE) {
            mainHandler.postDelayed(doneResetRunnable, DONE_DURATION_MS)
        }

        val frames = framesForState(newState)
        if (frames.isNotEmpty()) {
            ivPet?.setImageResource(frames[0])
        }
    }

    private fun framesForState(state: PetState): IntArray = when (state) {
        PetState.IDLE -> idleFrames
        PetState.WAKE -> wakeFrames
        PetState.WORK -> workFrames
        PetState.GENERATING -> genFrames
        PetState.DONE -> doneFrames
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchGestures(target: View) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var longPressTriggered = false
        var lastTapUpTime = 0L

        val singleTapRunnable = Runnable {
            lastTapUpTime = 0L
            onSingleTap()
        }

        val longPressRunnable = Runnable {
            if (!isDragging && isTouchActive) {
                longPressTriggered = true
                mainHandler.removeCallbacks(singleTapRunnable)
                lastTapUpTime = 0L
                target.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPress()
            }
        }

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wanderAnimator?.cancel()
                    isTouchActive = true
                    isDragging = false
                    longPressTriggered = false
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!longPressTriggered && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        mainHandler.removeCallbacks(longPressRunnable)
                        mainHandler.removeCallbacks(singleTapRunnable)
                        lastTapUpTime = 0L
                        if (!isDragging) {
                            isDragging = true
                            mainHandler.removeCallbacks(tapWakeResetRunnable)
                            PetStateManager.setState(PetState.WAKE)
                        }
                        val maxX = (resources.displayMetrics.widthPixels - (floatingView?.width ?: dpToPx(112))).coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - (floatingView?.height ?: dpToPx(112))).coerceAtLeast(0)
                        layoutParams.x = (startX + dx).roundToInt().coerceIn(0, maxX)
                        layoutParams.y = (startY + dy).roundToInt().coerceIn(0, maxY)
                        updateWindowLayoutSafely()
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isTouchActive = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (isDragging) {
                        isDragging = false
                        PetStateManager.restoreDefaultState()
                    } else if (!longPressTriggered && event.actionMasked == MotionEvent.ACTION_UP) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTapUpTime <= DOUBLE_TAP_WINDOW_MS) {
                            mainHandler.removeCallbacks(singleTapRunnable)
                            lastTapUpTime = 0L
                            onDoubleTap()
                        } else {
                            lastTapUpTime = now
                            mainHandler.postDelayed(singleTapRunnable, DOUBLE_TAP_WINDOW_MS)
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun onSingleTap() {
        mainHandler.removeCallbacks(tapWakeResetRunnable)
        PetStateManager.setState(PetState.WAKE)
        val lines = PetRepository.getBanterLines(this)
        val chosen = lines[Random.nextInt(lines.size)]
        showBubbleInternal(chosen, TAP_WAKE_DURATION_MS)
        mainHandler.postDelayed(tapWakeResetRunnable, TAP_WAKE_DURATION_MS)
    }

    private fun onDoubleTap() {
        mainHandler.removeCallbacks(tapWakeResetRunnable)
        PetStateManager.setState(PetState.WORK)
        val intent = Intent(this, MemoPopupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun onLongPress() {
        mainHandler.removeCallbacks(tapWakeResetRunnable)
        PetStateManager.setState(PetState.WORK)
        val intent = Intent(this, AiChatPopupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun performSmallWanderStep() {
        val view = floatingView ?: return
        val screenW = resources.displayMetrics.widthPixels
        val viewW = if (view.width > 0) view.width else dpToPx(112)
        val maxX = (screenW - viewW).coerceAtLeast(0)
        if (maxX <= 16) return

        val stepPx = dpToPx(Random.nextInt(36, 86))
        val moveRight = when {
            layoutParams.x <= dpToPx(24) -> true
            layoutParams.x >= maxX - dpToPx(24) -> false
            else -> Random.nextBoolean()
        }
        val targetX = if (moveRight) {
            (layoutParams.x + stepPx).coerceAtMost(maxX)
        } else {
            (layoutParams.x - stepPx).coerceAtLeast(0)
        }
        if (targetX == layoutParams.x) return

        // Flip pet horizontally to face walking direction
        ivPet?.scaleX = if (moveRight) -1f else 1f

        val fromX = layoutParams.x
        wanderAnimator?.cancel()
        wanderAnimator = ValueAnimator.ofInt(fromX, targetX).apply {
            duration = 650L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (currentState != PetState.IDLE || isDragging || isTouchActive) {
                    cancel()
                    return@addUpdateListener
                }
                layoutParams.x = anim.animatedValue as Int
                updateWindowLayoutSafely()
            }
            start()
        }
    }

    private fun showBubbleInternal(text: String, durationMs: Long) {
        val bubble = tvBubble ?: return
        mainHandler.removeCallbacks(hideBubbleRunnable)

        val wasHidden = bubble.visibility != View.VISIBLE
        bubble.text = text
        bubble.visibility = View.VISIBLE

        if (wasHidden) {
            val offset = dpToPx(34)
            val actualShift = minOf(offset, layoutParams.y)
            bubbleAppliedOffset = actualShift
            layoutParams.y = (layoutParams.y - actualShift).coerceAtLeast(0)
            updateWindowLayoutSafely()
        }

        mainHandler.postDelayed(hideBubbleRunnable, durationMs)
    }

    private fun hideBubbleInternal() {
        val bubble = tvBubble ?: return
        if (bubble.visibility == View.VISIBLE) {
            bubble.visibility = View.GONE
            if (bubbleAppliedOffset > 0) {
                val maxY = (resources.displayMetrics.heightPixels - dpToPx(112)).coerceAtLeast(0)
                layoutParams.y = (layoutParams.y + bubbleAppliedOffset).coerceAtMost(maxY)
                bubbleAppliedOffset = 0
                updateWindowLayoutSafely()
            }
        }
    }

    private fun updateWindowLayoutSafely() {
        val view = floatingView ?: return
        if (view.isAttachedToWindow) {
            try {
                windowManager.updateViewLayout(view, layoutParams)
            } catch (_: Exception) {
            }
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()
}
