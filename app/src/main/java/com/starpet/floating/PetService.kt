package com.starpet.floating

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

class PetService : Service() {

    companion object {
        const val ACTION_STOP = "com.starpet.floating.ACTION_STOP_PET"
        const val ACTION_TOGGLE_VISIBILITY = "com.starpet.floating.ACTION_TOGGLE_VISIBILITY"
        const val ACTION_SCREENSHOT_SOLVE = "com.starpet.floating.ACTION_SCREENSHOT_SOLVE"
        const val ACTION_TOGGLE_LOCK = "com.starpet.floating.ACTION_TOGGLE_LOCK"
        const val ACTION_START_FOCUS_TIMER = "com.starpet.floating.ACTION_START_FOCUS_TIMER"
        const val ACTION_STOP_FOCUS_TIMER = "com.starpet.floating.ACTION_STOP_FOCUS_TIMER"
        const val EXTRA_FOCUS_MINUTES = "extra_focus_minutes"

        private const val TAG = "PetService"
        private const val CHANNEL_ID = "starpet_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val BASE_PET_SIZE_DP = 104
        private const val FRAME_INTERVAL_MS = 140L
        private const val LONG_PRESS_MS = 500L
        private const val MULTI_TAP_WINDOW_MS = 260L
        private const val DONE_DURATION_MS = 2800L
        private const val TAP_WAKE_DURATION_MS = 2500L
        private const val QUICK_SOLVE_BUBBLE_TIMEOUT_MS = 5000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private var petMediaContainer: FrameLayout? = null
    private var ivPet: ImageView? = null
    private var texturePetVideo: TextureView? = null
    private var tvTimerBadge: TextView? = null
    private lateinit var layoutParams: WindowManager.LayoutParams

    // Separate overlay window for speech bubbles so showing a bubble NEVER resizes or shifts the pet
    private var speechBubbleView: View? = null
    private var tvSpeechBubble: TextView? = null
    private var speechBubbleParams: WindowManager.LayoutParams? = null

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
    private var edgeAnimator: ValueAnimator? = null
    private var facingScaleX: Float = 1f

    // Custom avatar runtime state
    private var customAvatarConfig: CustomAvatarConfig = CustomAvatarConfig()
    private var activeRenderKey: String? = null
    private var avatarLoadJob: Job? = null
    private var customStaticBitmap: Bitmap? = null
    private var customAnimatedFrames: List<Bitmap> = emptyList()
    private var activeAnimatedDrawable: Drawable? = null
    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var pendingVideoPath: String? = null
    private var currentVideoWidth: Int = 0
    private var currentVideoHeight: Int = 0
    private var isUsingBuiltinFrames: Boolean = true
    private var microAnimSet: AnimatorSet? = null

    // V2/V3 state flags
    private var appearanceConfig: AppearanceConfig = AppearanceConfig()
    private var isHiddenByUser = false
    private var isHiddenForCropOverlay = false
    private var isLandscape = false
    private var isIdleFaded = false
    private var isEdgeHidden = false
    private var edgeHiddenOnLeft = false
    private var lowBatteryAlertedInCycle = false
    private var focusTimerJob: Job? = null

    // Screenshot auto-solve monitor, quick bubble & floating crop overlay
    private lateinit var screenshotMonitor: ScreenshotMonitor
    private lateinit var cropOverlay: ScreenshotCropOverlay
    private var quickSolveBubbleView: View? = null
    private var pendingQuickScreenshot: DetectedScreenshot? = null

    private val quickBubbleAutoHideRunnable = Runnable {
        AppLogger.i(TAG, "Quick solve bubble auto-dismissed after 5s timeout")
        dismissQuickSolveBubble(animate = true)
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val pct = (level * 100f / scale).roundToInt()
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            val cfg = appearanceConfig
            if (isCharging || pct >= cfg.lowBatteryThreshold + 5) {
                lowBatteryAlertedInCycle = false
                return
            }

            if (cfg.lowBatteryAlertEnabled && pct <= cfg.lowBatteryThreshold && !lowBatteryAlertedInCycle) {
                lowBatteryAlertedInCycle = true
                if (!isHiddenByUser && !isHiddenForCropOverlay) {
                    resetIdleFadeTimer()
                    showBubbleInternal("电量只剩 ${pct}% 啦，快给手机充充电吧⚡", 4500L)
                }
            }
        }
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (isUsingBuiltinFrames) {
                val frames = framesForState(currentState)
                if (frames.isNotEmpty()) {
                    ivPet?.setImageResource(frames[currentFrameIndex % frames.size])
                    currentFrameIndex = (currentFrameIndex + 1) % frames.size
                }
            } else if (customAnimatedFrames.isNotEmpty()) {
                val bmp = customAnimatedFrames[currentFrameIndex % customAnimatedFrames.size]
                if (!bmp.isRecycled) {
                    ivPet?.setImageBitmap(bmp)
                }
                currentFrameIndex = (currentFrameIndex + 1) % customAnimatedFrames.size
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

    private val idleFadeRunnable = Runnable {
        if (appearanceConfig.idleFadeEnabled && !isTouchActive && !isDragging && floatingView != null) {
            isIdleFaded = true
            val targetAlpha = (appearanceConfig.idleFadeAlphaPercent / 100f).coerceIn(0.15f, 1f)
            floatingView?.animate()?.alpha(targetAlpha)?.setDuration(350L)?.start()
        }
    }

    private val wanderRunnable = object : Runnable {
        override fun run() {
            if (currentState == PetState.IDLE &&
                !isDragging &&
                !isTouchActive &&
                !isEdgeHidden &&
                !isHiddenByUser &&
                !isHiddenForCropOverlay &&
                !appearanceConfig.positionLocked &&
                !(appearanceConfig.autoHideLandscape && isLandscape) &&
                floatingView != null
            ) {
                performSmallWanderStep()
            }
            val nextDelay = Random.nextLong(3600L, 6200L)
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppLogger.i(TAG, "PetService onCreate")
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        appearanceConfig = PetRepository.loadAppearanceConfig(this)
        customAvatarConfig = PetRepository.loadCustomAvatarConfig(this)
        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        startForegroundSafely()

        val savedCompanion = PetRepository.loadCompanionWorkMode(this)
        PetStateManager.setCompanionWorkMode(savedCompanion)
        PetStateManager.setPetRunning(true)
        PetStateManager.setPetHiddenByUser(false)

        cropOverlay = ScreenshotCropOverlay(this, windowManager, serviceScope)
        screenshotMonitor = ScreenshotMonitor(this) { detected ->
            onNewScreenshotDetected(detected)
        }

        setupFloatingWindow()
        applyAppearanceConfig(resetFade = true)
        renderAvatarForState(currentState, forceReload = true)
        syncScreenshotMonitorState()
        observeStateFlows()
        registerBatteryReceiverSafely()

        // Greet on summon with WAKE + short welcome bubble
        PetStateManager.setState(PetState.WAKE)
        PetStateManager.showBubble("星宠上线啦！系统截屏弹「搜一下」· 长按聊 AI ✨", 2800L)
        mainHandler.postDelayed(tapWakeResetRunnable, 2400L)

        mainHandler.post(frameRunnable)
        mainHandler.postDelayed(wanderRunnable, 4200L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_VISIBILITY -> {
                isHiddenByUser = !isHiddenByUser
                PetStateManager.setPetHiddenByUser(isHiddenByUser)
                updateFloatingVisibility()
                refreshNotification()
                if (!isHiddenByUser) {
                    resetIdleFadeTimer()
                    showBubbleInternal("我回来啦✨", 1800L)
                }
            }

            ACTION_SCREENSHOT_SOLVE -> {
                triggerScreenshotSolve()
            }

            ACTION_TOGGLE_LOCK -> {
                val locked = PetRepository.togglePositionLocked(this)
                appearanceConfig = PetRepository.loadAppearanceConfig(this)
                refreshNotification()
                if (!isHiddenByUser && !isHiddenForCropOverlay) {
                    resetIdleFadeTimer()
                    showBubbleInternal(
                        if (locked) "位置已锁定，放心刷题滑动吧🔒" else "位置已解锁，可以自由拖动我啦🔓",
                        2200L
                    )
                }
            }

            ACTION_START_FOCUS_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_FOCUS_MINUTES, 25).coerceIn(1, 180)
                startFocusCountdown(minutes)
            }

            ACTION_STOP_FOCUS_TIMER -> {
                stopFocusCountdown(completed = false)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        updateFloatingVisibility()
        if (!isEdgeHidden) {
            clampFloatingPositionToScreen()
        } else {
            snapToCurrentEdgeHiddenSide(animate = false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        AppLogger.i(TAG, "PetService onDestroy")
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        if (::screenshotMonitor.isInitialized) {
            screenshotMonitor.destroy()
        }
        if (::cropOverlay.isInitialized) {
            cropOverlay.dismiss()
        }
        dismissQuickSolveBubble(animate = false)
        hideBubbleInternal()
        stopMicroAnimation()
        releaseCustomMediaResources()
        focusTimerJob?.cancel()
        serviceScope.cancel()
        wanderAnimator?.cancel()
        edgeAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        floatingView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        videoSurface?.release()
        videoSurface = null
        floatingView = null
        petMediaContainer = null
        ivPet = null
        texturePetVideo = null
        tvTimerBadge = null
        PetStateManager.setPetRunning(false)
        PetStateManager.restoreDefaultState()
    }

    private fun registerBatteryReceiverSafely() {
        try {
            ContextCompat.registerReceiver(
                this,
                batteryReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
        }
    }

    private fun startForegroundSafely() {
        createNotificationChannel()
        val notification = buildNotification()
        try {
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
            AppLogger.i(TAG, "Foreground service started (specialUse)")
        } catch (e: Exception) {
            AppLogger.e(TAG, "startForeground failed", e)
        }
    }

    private fun refreshNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            AppLogger.w(TAG, "refreshNotification failed", e)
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
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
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

        val toggleVisPending = PendingIntent.getService(
            this,
            10,
            Intent(this, PetService::class.java).apply { action = ACTION_TOGGLE_VISIBILITY },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val screenshotPending = PendingIntent.getService(
            this,
            11,
            Intent(this, PetService::class.java).apply { action = ACTION_SCREENSHOT_SOLVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleLockPending = PendingIntent.getService(
            this,
            12,
            Intent(this, PetService::class.java).apply { action = ACTION_TOGGLE_LOCK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val visLabel = if (isHiddenByUser) "显示桌宠" else "隐藏桌宠"
        val lockLabel = if (appearanceConfig.positionLocked) "解锁位置" else "锁定位置"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pet_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(mainPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, visLabel, toggleVisPending)
            .addAction(0, getString(R.string.action_screenshot_solve), screenshotPending)
            .addAction(0, lockLabel, toggleLockPending)
            .build()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun setupFloatingWindow() {
        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_pet, null)
        floatingView = view
        petMediaContainer = view.findViewById(R.id.petMediaContainer)
        ivPet = view.findViewById(R.id.ivPet)
        texturePetVideo = view.findViewById(R.id.texturePetVideo)
        tvTimerBadge = view.findViewById(R.id.tvTimerBadge)

        setupVideoTextureListener()

        val dm = resources.displayMetrics
        val petSizePx = scaledPetSizePx()
        val estViewW = petSizePx + dpToPx(8)
        val estViewH = petSizePx + dpToPx(8)
        val maxX = (dm.widthPixels - estViewW).coerceAtLeast(0)
        val minY = statusBarTopMarginPx()
        val maxY = (dm.heightPixels - estViewH).coerceAtLeast(minY)
        val savedPos = PetRepository.loadPetPosition(this)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedPos?.first?.coerceIn(0, maxX) ?: (dm.widthPixels - petSizePx - dpToPx(8)).coerceAtLeast(0)
            y = savedPos?.second?.coerceIn(minY, maxY) ?: (dm.heightPixels * 0.42f).roundToInt().coerceIn(minY, maxY)
        }

        setupTouchGestures(petMediaContainer!!)
        windowManager.addView(view, layoutParams)
        updateFloatingVisibility()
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
                    resetIdleFadeTimer()
                    showBubbleInternal(event.text, event.durationMs)
                    PetStateManager.clearBubbleEvent(event.id)
                }
            }
        }
        serviceScope.launch {
            PetStateManager.appearanceVersion.collectLatest {
                val prevLock = appearanceConfig.positionLocked
                appearanceConfig = PetRepository.loadAppearanceConfig(this@PetService)
                applyAppearanceConfig(resetFade = true)
                syncScreenshotMonitorState()
                if (prevLock != appearanceConfig.positionLocked) {
                    refreshNotification()
                }
            }
        }
        serviceScope.launch {
            PetStateManager.avatarVersion.collectLatest {
                customAvatarConfig = PetRepository.loadCustomAvatarConfig(this@PetService)
                AppLogger.i(TAG, "Custom avatar config refreshed: mode=${customAvatarConfig.mode.id}")
                renderAvatarForState(currentState, forceReload = true)
            }
        }
    }

    private fun applyAppearanceConfig(resetFade: Boolean) {
        val sizePx = scaledPetSizePx()
        petMediaContainer?.let { container ->
            val lp = container.layoutParams
            if (lp.width != sizePx || lp.height != sizePx) {
                lp.width = sizePx
                lp.height = sizePx
                container.layoutParams = lp
                container.requestLayout()
                container.post { updateVideoFitCenterTransform() }
            }
        }
        if (!appearanceConfig.edgeHalfHideEnabled && isEdgeHidden) {
            expandFromEdge(animate = true)
        } else if (!isEdgeHidden) {
            clampFloatingPositionToScreen()
        }
        updateFloatingVisibility()
        if (resetFade) {
            resetIdleFadeTimer()
        }
    }

    private fun updateFloatingVisibility() {
        val view = floatingView ?: return
        val shouldHide = isHiddenByUser ||
            isHiddenForCropOverlay ||
            (appearanceConfig.autoHideLandscape && isLandscape)
        view.visibility = if (shouldHide) View.INVISIBLE else View.VISIBLE
        if (shouldHide) {
            hideBubbleInternal()
        }
    }

    private fun resetIdleFadeTimer() {
        mainHandler.removeCallbacks(idleFadeRunnable)
        isIdleFaded = false
        val baseAlpha = (appearanceConfig.baseAlphaPercent / 100f).coerceIn(0.4f, 1f)
        floatingView?.animate()?.cancel()
        floatingView?.animate()?.alpha(baseAlpha)?.setDuration(200L)?.start()

        if (appearanceConfig.idleFadeEnabled) {
            mainHandler.postDelayed(idleFadeRunnable, appearanceConfig.idleFadeDelaySec * 1000L)
        }
    }

    private fun applyStateChange(newState: PetState) {
        val stateChanged = currentState != newState
        if (stateChanged) {
            currentState = newState
            currentFrameIndex = 0
        }
        mainHandler.removeCallbacks(doneResetRunnable)

        if (newState != PetState.IDLE) {
            wanderAnimator?.cancel()
            if (newState == PetState.WORK || newState == PetState.GENERATING || newState == PetState.DONE) {
                setFacingDirection(1f)
            }
        }

        if (newState == PetState.DONE) {
            mainHandler.postDelayed(doneResetRunnable, DONE_DURATION_MS)
        }

        renderAvatarForState(newState, forceReload = false)
    }

    private fun setFacingDirection(scaleX: Float) {
        facingScaleX = scaleX
        ivPet?.scaleX = scaleX
        texturePetVideo?.scaleX = scaleX
    }

    // ==================== Custom Avatar Rendering ====================

    private fun setupVideoTextureListener() {
        val tv = texturePetVideo ?: return
        tv.isOpaque = false
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                videoSurface?.release()
                videoSurface = Surface(surfaceTexture)
                val path = pendingVideoPath
                if (!path.isNullOrBlank()) {
                    startMediaPlayerWithSurface(path)
                }
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                updateVideoFitCenterTransform()
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                stopMediaPlayerOnly()
                videoSurface?.release()
                videoSurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
    }

    private fun renderAvatarForState(state: PetState, forceReload: Boolean) {
        val resolved = CustomAvatarHelper.resolveSlotForState(customAvatarConfig, state)
        if (resolved == null) {
            // Fall back to built-in default frames
            val builtinKey = "BUILTIN"
            if (forceReload || activeRenderKey != builtinKey) {
                releaseCustomMediaResources()
                activeRenderKey = builtinKey
                isUsingBuiltinFrames = true
                texturePetVideo?.visibility = View.GONE
                ivPet?.visibility = View.VISIBLE
                stopMicroAnimation()
            }
            val frames = framesForState(state)
            if (frames.isNotEmpty()) {
                ivPet?.setImageResource(frames[0])
            }
            return
        }

        val (slot, isSimpleOrFallback) = resolved
        val removeWhiteBg = customAvatarConfig.removeWhiteBackground
        val desiredKey = "${slot.filePath}|${slot.mediaType.id}|$removeWhiteBg"

        if (!forceReload && activeRenderKey == desiredKey) {
            // Same media already loaded (e.g., simple mode state transition): only refresh micro-animation
            updateMicroAnimationForState(state, shouldAnimate = isSimpleOrFallback || slot.mediaType == CustomMediaType.IMAGE)
            return
        }

        avatarLoadJob?.cancel()
        releaseCustomMediaResources()
        activeRenderKey = desiredKey
        isUsingBuiltinFrames = false

        val file = File(slot.filePath)
        if (!file.exists()) {
            AppLogger.w(TAG, "Custom avatar file missing (${slot.filePath}), falling back to default")
            fallbackToBuiltinAvatar(state)
            return
        }

        when (slot.mediaType) {
            CustomMediaType.VIDEO -> {
                if (!removeWhiteBg) {
                    showNativeVideoAvatar(file, state, isSimpleOrFallback)
                } else {
                    loadWhiteKeyedVideoFrames(file, state, isSimpleOrFallback, desiredKey)
                }
            }

            CustomMediaType.GIF -> {
                loadGifAvatar(file, removeWhiteBg, state, isSimpleOrFallback, desiredKey)
            }

            CustomMediaType.IMAGE -> {
                loadStaticImageAvatar(file, removeWhiteBg, state, desiredKey)
            }
        }
    }

    private fun showNativeVideoAvatar(file: File, state: PetState, isSimpleOrFallback: Boolean) {
        ivPet?.visibility = View.GONE
        texturePetVideo?.visibility = View.VISIBLE
        pendingVideoPath = file.absolutePath
        updateMicroAnimationForState(state, shouldAnimate = isSimpleOrFallback)

        val tv = texturePetVideo
        if (tv != null && tv.isAvailable) {
            if (videoSurface == null) {
                tv.surfaceTexture?.let { videoSurface = Surface(it) }
            }
            startMediaPlayerWithSurface(file.absolutePath)
        }
    }

    private fun startMediaPlayerWithSurface(filePath: String) {
        stopMediaPlayerOnly()
        val surface = videoSurface ?: return
        try {
            val mp = MediaPlayer().apply {
                setDataSource(filePath)
                setSurface(surface)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, width, height ->
                    currentVideoWidth = width
                    currentVideoHeight = height
                    updateVideoFitCenterTransform()
                }
                setOnPreparedListener { player ->
                    currentVideoWidth = player.videoWidth
                    currentVideoHeight = player.videoHeight
                    updateVideoFitCenterTransform()
                    player.start()
                }
                setOnErrorListener { _, what, extra ->
                    AppLogger.e(TAG, "MediaPlayer error (what=$what, extra=$extra) for $filePath, falling back")
                    mainHandler.post { fallbackToBuiltinAvatar(currentState) }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to start custom MP4 avatar $filePath", e)
            fallbackToBuiltinAvatar(currentState)
        }
    }

    private fun updateVideoFitCenterTransform() {
        val tv = texturePetVideo ?: return
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        val videoW = currentVideoWidth.toFloat()
        val videoH = currentVideoHeight.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoW <= 0f || videoH <= 0f) return

        val scale = min(viewW / videoW, viewH / videoH)
        val scaledW = videoW * scale
        val scaledH = videoH * scale
        val scaleX = scaledW / viewW
        val scaleY = scaledH / viewH
        val dx = (viewW - scaledW) / 2f
        val dy = (viewH - scaledH) / 2f

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY)
        matrix.postTranslate(dx, dy)
        tv.setTransform(matrix)
    }

    private fun loadWhiteKeyedVideoFrames(
        file: File,
        state: PetState,
        isSimpleOrFallback: Boolean,
        expectedKey: String
    ) {
        texturePetVideo?.visibility = View.GONE
        ivPet?.visibility = View.VISIBLE
        avatarLoadJob = serviceScope.launch {
            val frames = withContext(Dispatchers.IO) {
                CustomAvatarHelper.extractVideoFramesWithWhiteKey(file, maxSidePx = 320, maxFrames = 14)
            }
            if (activeRenderKey != expectedKey) {
                frames.forEach { if (!it.isRecycled) it.recycle() }
                return@launch
            }
            if (frames.isEmpty()) {
                AppLogger.w(TAG, "White-key video frame extraction returned empty for ${file.name}, falling back to native video")
                showNativeVideoAvatar(file, state, isSimpleOrFallback)
                return@launch
            }
            customAnimatedFrames = frames
            currentFrameIndex = 0
            ivPet?.setImageBitmap(frames[0])
            updateMicroAnimationForState(state, shouldAnimate = isSimpleOrFallback)
        }
    }

    private fun loadGifAvatar(
        file: File,
        removeWhiteBg: Boolean,
        state: PetState,
        isSimpleOrFallback: Boolean,
        expectedKey: String
    ) {
        texturePetVideo?.visibility = View.GONE
        ivPet?.visibility = View.VISIBLE
        avatarLoadJob = serviceScope.launch {
            if (!removeWhiteBg && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val drawable = withContext(Dispatchers.IO) {
                    CustomAvatarHelper.decodeGifDrawableNative(file, maxSidePx = 512)
                }
                if (activeRenderKey != expectedKey) return@launch
                if (drawable != null) {
                    activeAnimatedDrawable = drawable
                    ivPet?.setImageDrawable(drawable)
                    if (drawable is AnimatedImageDrawable) {
                        drawable.start()
                    }
                    updateMicroAnimationForState(state, shouldAnimate = isSimpleOrFallback)
                    return@launch
                }
            }

            val frames = withContext(Dispatchers.IO) {
                CustomAvatarHelper.extractGifFrames(
                    file = file,
                    maxSidePx = if (removeWhiteBg) 320 else 420,
                    maxFrames = 14,
                    removeWhiteBg = removeWhiteBg
                )
            }
            if (activeRenderKey != expectedKey) {
                frames.forEach { if (!it.isRecycled) it.recycle() }
                return@launch
            }
            if (frames.isEmpty()) {
                AppLogger.e(TAG, "Failed to decode custom GIF ${file.name}, falling back to default")
                fallbackToBuiltinAvatar(state)
                return@launch
            }
            customAnimatedFrames = frames
            currentFrameIndex = 0
            ivPet?.setImageBitmap(frames[0])
            updateMicroAnimationForState(state, shouldAnimate = isSimpleOrFallback)
        }
    }

    private fun loadStaticImageAvatar(
        file: File,
        removeWhiteBg: Boolean,
        state: PetState,
        expectedKey: String
    ) {
        texturePetVideo?.visibility = View.GONE
        ivPet?.visibility = View.VISIBLE
        avatarLoadJob = serviceScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                CustomAvatarHelper.decodeStaticBitmap(file, maxSidePx = 512, removeWhiteBg = removeWhiteBg)
            }
            if (activeRenderKey != expectedKey) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                return@launch
            }
            if (bmp == null) {
                AppLogger.e(TAG, "Failed to decode custom image ${file.name}, falling back to default")
                fallbackToBuiltinAvatar(state)
                return@launch
            }
            customStaticBitmap = bmp
            ivPet?.setImageBitmap(bmp)
            updateMicroAnimationForState(state, shouldAnimate = true)
        }
    }

    private fun fallbackToBuiltinAvatar(state: PetState) {
        releaseCustomMediaResources()
        activeRenderKey = "BUILTIN_FALLBACK"
        isUsingBuiltinFrames = true
        texturePetVideo?.visibility = View.GONE
        ivPet?.visibility = View.VISIBLE
        stopMicroAnimation()
        val frames = framesForState(state)
        if (frames.isNotEmpty()) {
            ivPet?.setImageResource(frames[0])
        }
    }

    private fun updateMicroAnimationForState(state: PetState, shouldAnimate: Boolean) {
        stopMicroAnimation()
        val target = petMediaContainer ?: return
        if (!shouldAnimate) return

        when (state) {
            PetState.IDLE -> {
                val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 1f, 1.03f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 2200L
                }
                val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 1f, 1.03f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 2200L
                }
                microAnimSet = AnimatorSet().apply {
                    playTogether(sx, sy)
                    start()
                }
            }

            PetState.WAKE -> {
                val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 1f, 1.12f, 0.96f, 1f).apply {
                    duration = 360L
                }
                val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 1f, 1.12f, 0.96f, 1f).apply {
                    duration = 360L
                }
                microAnimSet = AnimatorSet().apply {
                    playTogether(sx, sy)
                    start()
                }
            }

            PetState.WORK -> {
                val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 1f, 1.045f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1400L
                }
                val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 1f, 1.045f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 1400L
                }
                microAnimSet = AnimatorSet().apply {
                    playTogether(sx, sy)
                    start()
                }
            }

            PetState.GENERATING -> {
                val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 1f, 1.09f, 0.97f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 720L
                }
                val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 1f, 1.09f, 0.97f, 1f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    duration = 720L
                }
                microAnimSet = AnimatorSet().apply {
                    playTogether(sx, sy)
                    start()
                }
            }

            PetState.DONE -> {
                val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 1f, 1.15f, 0.95f, 1.08f, 1f).apply {
                    duration = 560L
                }
                val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 1f, 1.15f, 0.95f, 1.08f, 1f).apply {
                    duration = 560L
                }
                microAnimSet = AnimatorSet().apply {
                    playTogether(sx, sy)
                    start()
                }
            }
        }
    }

    private fun stopMicroAnimation() {
        microAnimSet?.cancel()
        microAnimSet = null
        petMediaContainer?.scaleX = 1f
        petMediaContainer?.scaleY = 1f
    }

    private fun stopMediaPlayerOnly() {
        mediaPlayer?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.reset()
                mp.release()
            } catch (_: Exception) {
            }
        }
        mediaPlayer = null
    }

    private fun releaseCustomMediaResources() {
        avatarLoadJob?.cancel()
        avatarLoadJob = null
        pendingVideoPath = null
        currentVideoWidth = 0
        currentVideoHeight = 0
        stopMediaPlayerOnly()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (activeAnimatedDrawable as? AnimatedImageDrawable)?.stop()
        }
        activeAnimatedDrawable = null

        ivPet?.setImageDrawable(null)

        customStaticBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        customStaticBitmap = null

        if (customAnimatedFrames.isNotEmpty()) {
            val toRecycle = customAnimatedFrames
            customAnimatedFrames = emptyList()
            toRecycle.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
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
        // Drag threshold: system scaledTouchSlop with a minimum floor of 12dp to prevent tap jitter
        val dragThresholdPx = max(
            ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
            dpToPx(12).toFloat()
        )
        var initialTouchX = 0f
        var initialTouchY = 0f
        var initialX = 0
        var initialY = 0
        var longPressTriggered = false
        var movedBeyondSlop = false
        var wasFadedOnDown = false
        var tapCount = 0

        val tapCommitRunnable = Runnable {
            val count = tapCount
            tapCount = 0
            val cfg = PetRepository.loadGestureConfig(this)
            when (count) {
                1 -> executeGestureAction(cfg.singleTap)
                2 -> executeGestureAction(cfg.doubleTap)
            }
        }

        val longPressRunnable = Runnable {
            if (!isDragging && !movedBeyondSlop && isTouchActive) {
                val cfg = PetRepository.loadGestureConfig(this)
                if (cfg.longPress != GestureAction.NONE) {
                    longPressTriggered = true
                    mainHandler.removeCallbacks(tapCommitRunnable)
                    tapCount = 0
                    target.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    executeGestureAction(cfg.longPress)
                }
            }
        }

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Strictly record initial coordinates only; NEVER update window layout here
                    wanderAnimator?.cancel()
                    edgeAnimator?.cancel()
                    wasFadedOnDown = isIdleFaded
                    resetIdleFadeTimer()
                    isTouchActive = true
                    isDragging = false
                    movedBeyondSlop = false
                    longPressTriggered = false
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY

                    if (!isDragging) {
                        val distance = hypot(dx.toDouble(), dy.toDouble())
                        if (longPressTriggered || distance <= dragThresholdPx) {
                            // Strictly never mutate params.x/y or call updateViewLayout while not dragging
                            return@setOnTouchListener true
                        }
                        movedBeyondSlop = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        if (appearanceConfig.positionLocked) {
                            // Position is locked: do not enter drag or modify window layout
                            return@setOnTouchListener true
                        }
                        mainHandler.removeCallbacks(tapCommitRunnable)
                        tapCount = 0
                        isDragging = true
                        isEdgeHidden = false
                        hideBubbleInternal()
                        mainHandler.removeCallbacks(tapWakeResetRunnable)
                        PetStateManager.setState(PetState.WAKE)
                    }

                    // Active drag: compute smoothly from initialX + dx, initialY + dy (Gravity.TOP | START)
                    val maxX = maxVisibleX()
                    val minY = statusBarTopMarginPx()
                    val maxY = maxVisibleY()
                    layoutParams.x = (initialX + dx).roundToInt().coerceIn(-dpToPx(24), maxX + dpToPx(24))
                    layoutParams.y = (initialY + dy).roundToInt().coerceIn(minY, maxY)
                    updateWindowLayoutSafely()
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isTouchActive = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    resetIdleFadeTimer()

                    if (isDragging) {
                        // End drag, snap/clamp and persist final position; do NOT trigger clicks
                        isDragging = false
                        PetStateManager.restoreDefaultState()
                        handleDragReleaseSnap(persistPosition = true)
                    } else if (!longPressTriggered && !movedBeyondSlop && event.actionMasked == MotionEvent.ACTION_UP) {
                        // Pure tap: never move position or overwrite saved coordinates
                        if (isEdgeHidden) {
                            tapCount = 0
                            mainHandler.removeCallbacks(tapCommitRunnable)
                            expandFromEdge(animate = true)
                            return@setOnTouchListener true
                        }

                        if (wasFadedOnDown && appearanceConfig.wakeOnlyOnFirstTapWhenFaded) {
                            tapCount = 0
                            mainHandler.removeCallbacks(tapCommitRunnable)
                            return@setOnTouchListener true
                        }

                        val cfg = PetRepository.loadGestureConfig(this)
                        val hasDouble = cfg.doubleTap != GestureAction.NONE
                        val hasTriple = cfg.tripleTap != GestureAction.NONE

                        tapCount++
                        mainHandler.removeCallbacks(tapCommitRunnable)

                        when (tapCount) {
                            1 -> {
                                if (!hasDouble && !hasTriple) {
                                    tapCount = 0
                                    executeGestureAction(cfg.singleTap)
                                } else {
                                    mainHandler.postDelayed(tapCommitRunnable, MULTI_TAP_WINDOW_MS)
                                }
                            }
                            2 -> {
                                if (!hasTriple) {
                                    tapCount = 0
                                    executeGestureAction(cfg.doubleTap)
                                } else {
                                    mainHandler.postDelayed(tapCommitRunnable, MULTI_TAP_WINDOW_MS)
                                }
                            }
                            else -> {
                                tapCount = 0
                                executeGestureAction(cfg.tripleTap)
                            }
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun executeGestureAction(action: GestureAction) {
        when (action) {
            GestureAction.NONE -> Unit

            GestureAction.BANTER -> {
                mainHandler.removeCallbacks(tapWakeResetRunnable)
                PetStateManager.setState(PetState.WAKE)
                val lines = PetRepository.getBanterLines(this)
                val chosen = lines[Random.nextInt(lines.size)]
                showBubbleInternal(chosen, TAP_WAKE_DURATION_MS)
                mainHandler.postDelayed(tapWakeResetRunnable, TAP_WAKE_DURATION_MS)
            }

            GestureAction.OPEN_AI_CHAT -> {
                mainHandler.removeCallbacks(tapWakeResetRunnable)
                PetStateManager.setState(PetState.WORK)
                startActivity(Intent(this, AiChatPopupActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }

            GestureAction.OPEN_MEMO -> {
                mainHandler.removeCallbacks(tapWakeResetRunnable)
                PetStateManager.setState(PetState.WORK)
                startActivity(Intent(this, MemoPopupActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }

            GestureAction.SCREENSHOT_SOLVE -> {
                triggerScreenshotSolve()
            }

            GestureAction.CLIPBOARD_EXPLAIN -> {
                startActivity(Intent(this, ClipboardRelayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                })
            }

            GestureAction.FOCUS_TIMER -> {
                startActivity(Intent(this, FocusTimerDialogActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }

            GestureAction.TOGGLE_COMPANION_WORK -> {
                val next = !PetRepository.loadCompanionWorkMode(this)
                PetRepository.saveCompanionWorkMode(this, next)
                PetStateManager.setCompanionWorkMode(next)
                showBubbleInternal(
                    if (next) "陪伴工作模式已开启，戴上耳机陪你加油🎧" else "下班啦~ 恢复自由溜达模式✨",
                    2400L
                )
            }

            GestureAction.TOGGLE_EDGE_HIDE -> {
                if (isEdgeHidden) {
                    expandFromEdge(animate = true)
                } else {
                    val centerX = layoutParams.x + currentViewWidth() / 2
                    edgeHiddenOnLeft = centerX < resources.displayMetrics.widthPixels / 2
                    isEdgeHidden = true
                    snapToCurrentEdgeHiddenSide(animate = true)
                }
            }

            GestureAction.CYCLE_API_PROFILE -> {
                val next = PetRepository.cycleNextChatProfile(this)
                if (next != null) {
                    showBubbleInternal("已切换日常模型：${next.name} (${next.model})", 2600L)
                } else {
                    showBubbleInternal("接口库还没有档案，先去主界面添加一个吧", 2400L)
                }
            }

            GestureAction.TOGGLE_LOCK_POSITION -> {
                val locked = PetRepository.togglePositionLocked(this)
                appearanceConfig = PetRepository.loadAppearanceConfig(this)
                refreshNotification()
                showBubbleInternal(
                    if (locked) "位置已锁定🔒（仍支持点击手势）" else "位置已解锁🔓（可自由拖动）",
                    2200L
                )
            }

            GestureAction.OPEN_MAIN -> {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
        }
    }

    // ==================== Screenshot Monitor & Anti-Disturb Bubble ====================

    private fun syncScreenshotMonitorState() {
        if (!::screenshotMonitor.isInitialized) return
        if (appearanceConfig.screenshotAutoSolveEnabled) {
            screenshotMonitor.start()
        } else {
            screenshotMonitor.stop()
            dismissQuickSolveBubble(animate = false)
        }
    }

    private fun onNewScreenshotDetected(detected: DetectedScreenshot) {
        if (!appearanceConfig.screenshotAutoSolveEnabled) return
        if (::cropOverlay.isInitialized && cropOverlay.isVisible()) {
            AppLogger.i(TAG, "Crop overlay already visible, skipping quick bubble for id=${detected.mediaId}")
            return
        }
        if (!PermissionHelper.hasOverlayPermission(this)) {
            AppLogger.w(TAG, "Cannot show quick solve bubble: overlay permission not granted")
            return
        }
        showQuickSolveBubble(detected)
    }

    @SuppressLint("InflateParams")
    private fun showQuickSolveBubble(detected: DetectedScreenshot) {
        dismissQuickSolveBubble(animate = false)
        pendingQuickScreenshot = detected

        val bubbleView = LayoutInflater.from(this).inflate(R.layout.layout_quick_solve_bubble, null)
        val tvAction = bubbleView.findViewById<TextView>(R.id.tvQuickSolveAction)
        tvAction.text = if (appearanceConfig.screenshotMode == ScreenshotMode.CROP_REGION) {
            "🔍 搜一下"
        } else {
            "🔍 全屏搜"
        }

        val dm = resources.displayMetrics
        val approxBubbleW = dpToPx(104)
        val approxBubbleH = dpToPx(42)
        val minY = statusBarTopMarginPx() + dpToPx(8)
        val maxY = (dm.heightPixels - approxBubbleH - dpToPx(32)).coerceAtLeast(minY)
        val maxX = (dm.widthPixels - approxBubbleW - dpToPx(8)).coerceAtLeast(dpToPx(8))

        val petVisible = floatingView?.visibility == View.VISIBLE
        val targetX: Int
        val targetY: Int
        if (petVisible) {
            val petCenterX = layoutParams.x + currentViewWidth() / 2
            targetX = (petCenterX - approxBubbleW / 2).coerceIn(dpToPx(8), maxX)
            val aboveY = layoutParams.y - approxBubbleH - dpToPx(6)
            targetY = if (aboveY >= minY) {
                aboveY
            } else {
                (layoutParams.y + currentViewHeight() + dpToPx(6)).coerceIn(minY, maxY)
            }
        } else {
            targetX = maxX
            targetY = (dm.heightPixels * 0.36f).roundToInt().coerceIn(minY, maxY)
        }

        val bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
        }

        bubbleView.alpha = 0f
        bubbleView.scaleX = 0.85f
        bubbleView.scaleY = 0.85f

        tvAction.setOnClickListener {
            val shot = pendingQuickScreenshot
            dismissQuickSolveBubble(animate = false)
            if (shot != null) {
                AppLogger.i(
                    TAG,
                    "User tapped quick solve bubble for id=${shot.mediaId}, mode=${appearanceConfig.screenshotMode.id}"
                )
                handleScreenshotSolve(shot.contentUri)
            }
        }

        try {
            windowManager.addView(bubbleView, bubbleParams)
            quickSolveBubbleView = bubbleView
            bubbleView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .start()
            mainHandler.removeCallbacks(quickBubbleAutoHideRunnable)
            mainHandler.postDelayed(quickBubbleAutoHideRunnable, QUICK_SOLVE_BUBBLE_TIMEOUT_MS)
            AppLogger.i(TAG, "Quick solve bubble displayed for id=${detected.mediaId} (auto-hide in 5s)")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to show quick solve bubble", e)
            pendingQuickScreenshot = null
        }
    }

    private fun dismissQuickSolveBubble(animate: Boolean) {
        mainHandler.removeCallbacks(quickBubbleAutoHideRunnable)
        val view = quickSolveBubbleView ?: run {
            pendingQuickScreenshot = null
            return
        }
        quickSolveBubbleView = null
        pendingQuickScreenshot = null

        if (!animate) {
            removeViewSafely(view)
            return
        }

        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .scaleX(0.88f)
            .scaleY(0.88f)
            .setDuration(240L)
            .withEndAction { removeViewSafely(view) }
            .start()
    }

    private fun removeViewSafely(view: View) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.removeView(view)
            }
        } catch (_: Exception) {
        }
    }

    private fun triggerScreenshotSolve() {
        if (!PermissionHelper.hasAnyMediaPermission(this)) {
            AppLogger.w(TAG, "Manual screenshot solve blocked: missing photo permission")
            Toast.makeText(
                this,
                "请先在星宠主界面授予「相册/照片读取权限」（Android 14+ 请选全部允许）",
                Toast.LENGTH_LONG
            ).show()
            showBubbleInternal("请先在主界面开启照片权限哦📷", 3000L)
            return
        }

        serviceScope.launch {
            val latest = screenshotMonitor.queryLatestScreenshot()
            if (latest == null) {
                AppLogger.i(TAG, "Manual screenshot solve: no recent screenshot found in MediaStore")
                Toast.makeText(
                    this@PetService,
                    "未读取到系统截屏，请先使用手机截屏键截图（Android 14+ 请确认已选「全部允许」）",
                    Toast.LENGTH_LONG
                ).show()
                showBubbleInternal("先用系统截屏再点「搜一下」哦✨", 2800L)
            } else {
                AppLogger.i(TAG, "Manual screenshot solve using latest screenshot id=${latest.mediaId}")
                handleScreenshotSolve(latest.contentUri)
            }
        }
    }

    private fun handleScreenshotSolve(screenshotUri: Uri) {
        when (appearanceConfig.screenshotMode) {
            ScreenshotMode.FULL_SCREEN -> {
                showBubbleInternal("正在准备整屏题目...", 2000L)
                serviceScope.launch {
                    val savedFile = withContext(Dispatchers.IO) {
                        ImageUtils.copyUriToCompressedCacheJpeg(
                            context = this@PetService,
                            uri = screenshotUri,
                            maxSidePx = 1280,
                            quality = 82
                        )
                    }
                    if (savedFile == null) {
                        AppLogger.e(TAG, "Full-screen screenshot compress failed for uri=$screenshotUri")
                        Toast.makeText(this@PetService, "截屏读取失败，请确认照片权限已全部允许", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    launchAiChatWithImage(savedFile.absolutePath)
                }
            }

            ScreenshotMode.CROP_REGION -> {
                if (!PermissionHelper.hasOverlayPermission(this)) {
                    Toast.makeText(this, "请先开启悬浮窗权限才能显示框选层", Toast.LENGTH_LONG).show()
                    return
                }
                hideBubbleInternal()
                isHiddenForCropOverlay = true
                updateFloatingVisibility()

                cropOverlay.show(
                    screenshotUri = screenshotUri,
                    onConfirmed = { croppedPath ->
                        isHiddenForCropOverlay = false
                        updateFloatingVisibility()
                        launchAiChatWithImage(croppedPath)
                    },
                    onDismissed = {
                        isHiddenForCropOverlay = false
                        updateFloatingVisibility()
                    }
                )
            }
        }
    }

    private fun launchAiChatWithImage(imagePath: String) {
        val solvePrompt = PetRepository.loadAppearanceConfig(this).solvePrompt
        val chatIntent = Intent(this, AiChatPopupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(AiChatPopupActivity.EXTRA_IMAGE_PATH, imagePath)
            putExtra(AiChatPopupActivity.EXTRA_AUTO_PROMPT, solvePrompt)
            putExtra(AiChatPopupActivity.EXTRA_AUTO_SEND, true)
        }
        try {
            startActivity(chatIntent)
            AppLogger.i(TAG, "Launched AiChatPopupActivity with image=$imagePath")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to launch AiChatPopupActivity from PetService", e)
            Toast.makeText(
                this,
                "无法自动弹出 AI 对话窗（若为小米/OPPO，请在系统权限开启「后台弹出界面」）",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ==================== Focus Countdown Timer ====================

    private fun startFocusCountdown(minutes: Int) {
        focusTimerJob?.cancel()
        val totalSec = minutes * 60
        PetStateManager.updateFocusTimer(totalSec, totalSec)
        PetStateManager.setState(PetState.WORK)
        resetIdleFadeTimer()
        updateTimerBadgeText(totalSec)
        showBubbleInternal("开始 $minutes 分钟专注倒计时，星宠陪你一起加油🔥", 2600L)

        focusTimerJob = serviceScope.launch {
            var remaining = totalSec
            while (remaining > 0) {
                delay(1000L)
                remaining--
                PetStateManager.updateFocusTimer(remaining, totalSec)
                updateTimerBadgeText(remaining)
            }
            stopFocusCountdown(completed = true)
        }
    }

    private fun stopFocusCountdown(completed: Boolean) {
        focusTimerJob?.cancel()
        focusTimerJob = null
        PetStateManager.updateFocusTimer(0, 0)
        tvTimerBadge?.visibility = View.GONE

        if (completed) {
            vibrateGently()
            resetIdleFadeTimer()
            PetStateManager.triggerDone("专注完成啦！辛苦了，休息一下吧🎉")
        } else {
            PetStateManager.restoreDefaultState()
            showBubbleInternal("专注倒计时已结束，记得劳逸结合哦~", 2200L)
        }
    }

    private fun updateTimerBadgeText(remainingSec: Int) {
        val badge = tvTimerBadge ?: return
        if (remainingSec <= 0) {
            badge.visibility = View.GONE
            return
        }
        val m = remainingSec / 60
        val s = remainingSec % 60
        badge.text = String.format(Locale.US, "⏱ %02d:%02d", m, s)
        badge.visibility = View.VISIBLE
    }

    private fun vibrateGently() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                val pattern = longArrayOf(0L, 120L, 100L, 180L)
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            }
        } catch (_: Exception) {
        }
    }

    // ==================== Edge Half-Hide & Wander ====================

    private fun handleDragReleaseSnap(persistPosition: Boolean = false) {
        val maxX = maxVisibleX()
        if (appearanceConfig.edgeHalfHideEnabled) {
            val threshold = dpToPx(24)
            if (layoutParams.x <= threshold) {
                isEdgeHidden = true
                edgeHiddenOnLeft = true
                snapToCurrentEdgeHiddenSide(animate = true)
                if (persistPosition) {
                    PetRepository.savePetPosition(this, 0, layoutParams.y)
                }
                return
            } else if (layoutParams.x >= maxX - threshold) {
                isEdgeHidden = true
                edgeHiddenOnLeft = false
                snapToCurrentEdgeHiddenSide(animate = true)
                if (persistPosition) {
                    PetRepository.savePetPosition(this, maxX, layoutParams.y)
                }
                return
            }
        }
        clampFloatingPositionToScreen()
        if (persistPosition) {
            PetRepository.savePetPosition(this, layoutParams.x, layoutParams.y)
        }
    }

    private fun snapToCurrentEdgeHiddenSide(animate: Boolean) {
        hideBubbleInternal()
        val viewW = currentViewWidth()
        val screenW = resources.displayMetrics.widthPixels
        val targetX = if (edgeHiddenOnLeft) {
            -(viewW / 2)
        } else {
            screenW - (viewW / 2)
        }
        if (!animate) {
            layoutParams.x = targetX
            updateWindowLayoutSafely()
            return
        }
        animateWindowX(targetX, 240L)
    }

    private fun expandFromEdge(animate: Boolean) {
        isEdgeHidden = false
        val targetX = if (edgeHiddenOnLeft) 0 else maxVisibleX()
        if (!animate) {
            layoutParams.x = targetX
            updateWindowLayoutSafely()
            return
        }
        animateWindowX(targetX, 240L)
    }

    private fun animateWindowX(targetX: Int, durationMs: Long) {
        edgeAnimator?.cancel()
        val fromX = layoutParams.x
        if (fromX == targetX) return
        edgeAnimator = ValueAnimator.ofInt(fromX, targetX).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                layoutParams.x = anim.animatedValue as Int
                updateWindowLayoutSafely()
            }
            start()
        }
    }

    private fun clampFloatingPositionToScreen() {
        val maxX = maxVisibleX()
        val minY = statusBarTopMarginPx()
        val maxY = maxVisibleY()
        layoutParams.x = layoutParams.x.coerceIn(0, maxX)
        layoutParams.y = layoutParams.y.coerceIn(minY, maxY)
        updateWindowLayoutSafely()
    }

    private fun performSmallWanderStep() {
        val maxX = maxVisibleX()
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

        setFacingDirection(if (moveRight) -1f else 1f)

        val fromX = layoutParams.x
        wanderAnimator?.cancel()
        wanderAnimator = ValueAnimator.ofInt(fromX, targetX).apply {
            duration = 650L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (currentState != PetState.IDLE || isDragging || isTouchActive || isEdgeHidden || appearanceConfig.positionLocked) {
                    cancel()
                    return@addUpdateListener
                }
                layoutParams.x = anim.animatedValue as Int
                updateWindowLayoutSafely()
            }
            start()
        }
    }

    @SuppressLint("InflateParams")
    private fun showBubbleInternal(text: String, durationMs: Long) {
        if (floatingView?.visibility != View.VISIBLE) return
        mainHandler.removeCallbacks(hideBubbleRunnable)

        val dm = resources.displayMetrics
        val bubbleView = speechBubbleView ?: LayoutInflater.from(this)
            .inflate(R.layout.layout_pet_speech_bubble, null).also { v ->
                speechBubbleView = v
                tvSpeechBubble = v.findViewById(R.id.tvSpeechBubble)
            }
        val tv = tvSpeechBubble ?: return
        tv.text = text

        // Measure actual bubble dimensions so we place it neatly above/below the pet without shifting the pet
        val maxWSpec = View.MeasureSpec.makeMeasureSpec(dm.widthPixels - dpToPx(24), View.MeasureSpec.AT_MOST)
        val maxHSpec = View.MeasureSpec.makeMeasureSpec(dm.heightPixels / 3, View.MeasureSpec.AT_MOST)
        bubbleView.measure(maxWSpec, maxHSpec)
        val bubbleW = bubbleView.measuredWidth.coerceAtLeast(dpToPx(64))
        val bubbleH = bubbleView.measuredHeight.coerceAtLeast(dpToPx(32))

        val petCenterX = layoutParams.x + currentViewWidth() / 2
        val minX = dpToPx(8)
        val maxX = (dm.widthPixels - bubbleW - dpToPx(8)).coerceAtLeast(minX)
        val targetX = (petCenterX - bubbleW / 2).coerceIn(minX, maxX)

        val minY = statusBarTopMarginPx() + dpToPx(6)
        val aboveY = layoutParams.y - bubbleH - dpToPx(4)
        val maxY = (dm.heightPixels - bubbleH - dpToPx(24)).coerceAtLeast(minY)
        val targetY = if (aboveY >= minY) {
            aboveY
        } else {
            (layoutParams.y + currentViewHeight() + dpToPx(4)).coerceIn(minY, maxY)
        }

        val params = speechBubbleParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }.also { speechBubbleParams = it }

        params.x = targetX
        params.y = targetY

        try {
            if (bubbleView.isAttachedToWindow) {
                windowManager.updateViewLayout(bubbleView, params)
            } else {
                windowManager.addView(bubbleView, params)
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to display speech bubble overlay", e)
        }

        mainHandler.postDelayed(hideBubbleRunnable, durationMs)
    }

    private fun hideBubbleInternal() {
        mainHandler.removeCallbacks(hideBubbleRunnable)
        val view = speechBubbleView ?: return
        removeViewSafely(view)
    }

    private fun scaledPetSizePx(): Int {
        val basePx = dpToPx(BASE_PET_SIZE_DP)
        return (basePx * appearanceConfig.petScalePercent / 100f).roundToInt().coerceAtLeast(dpToPx(32))
    }

    private fun currentViewWidth(): Int {
        val w = floatingView?.width ?: 0
        return if (w > 0) w else scaledPetSizePx() + dpToPx(8)
    }

    private fun currentViewHeight(): Int {
        val h = floatingView?.height ?: 0
        return if (h > 0) h else scaledPetSizePx() + dpToPx(8)
    }

    private fun maxVisibleX(): Int =
        (resources.displayMetrics.widthPixels - currentViewWidth()).coerceAtLeast(0)

    private fun maxVisibleY(): Int =
        (resources.displayMetrics.heightPixels - currentViewHeight()).coerceAtLeast(statusBarTopMarginPx())

    private fun statusBarTopMarginPx(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dpToPx(24)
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
