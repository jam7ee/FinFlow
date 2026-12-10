package dev.jdtech.jellyfin

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Rational
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import dagger.hilt.android.AndroidEntryPoint
import dev.jdtech.jellyfin.databinding.ActivityPlayerBinding
import dev.jdtech.jellyfin.player.local.R as PlayerR
import dev.jdtech.jellyfin.player.local.presentation.PlayerEvents
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel
import dev.jdtech.jellyfin.presentation.player.BitrateSelectionDialogFragment
import dev.jdtech.jellyfin.presentation.player.SpeedSelectionDialogFragment
import dev.jdtech.jellyfin.presentation.player.TrackSelectionDialogFragment
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.utils.PlayerGestureHelper
import dev.jdtech.jellyfin.utils.PreviewScrubListener
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

var isControlsLocked: Boolean = false

@AndroidEntryPoint
class PlayerActivity : BasePlayerActivity() {

    @Inject lateinit var appPreferences: AppPreferences

    lateinit var binding: ActivityPlayerBinding
    private var playerGestureHelper: PlayerGestureHelper? = null
    override val viewModel: PlayerViewModel by viewModels()
    private var previewScrubListener: PreviewScrubListener? = null
    private var wasZoom: Boolean = false
    private var skipButtonTimeoutExpired: Boolean = true

    private lateinit var skipSegmentButton: Button

    private val isPipSupported by lazy {
        // Check if device has PiP feature
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            return@lazy false
        }

        // Check if PiP is enabled for the app
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager?
        appOps?.checkOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
            Process.myUid(),
            packageName,
        ) == AppOpsManager.MODE_ALLOWED
    }

    private val handler = Handler(Looper.getMainLooper())
    private val skipButtonTimeout = Runnable {
        if (!binding.playerView.isControllerFullyVisible) {
            skipSegmentButton.isVisible = false
            skipButtonTimeoutExpired = true
        }
    }
    private val subtitleOffsetTimeout = Runnable { exitSubtitleOffsetMode() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val extras = intent.extras!!
        val itemId = UUID.fromString(extras.getString("itemId"))
        val itemKind = extras.getString("itemKind")
        val startFromBeginning = extras.getBoolean("startFromBeginning")
        val audioStreamIndex =
            if (extras.containsKey("audioStreamIndex")) extras.getInt("audioStreamIndex") else null
        val subtitleStreamIndex =
            if (extras.containsKey("subtitleStreamIndex")) {
                extras.getInt("subtitleStreamIndex")
            } else {
                null
            }

        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.playerView.player = viewModel.player
        binding.playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                if (visibility == View.GONE) {
                    hideSystemUI()
                }
            },
        )

        val playerControls = binding.playerView.findViewById<View>(R.id.player_controls)
        val lockedControls = binding.playerView.findViewById<View>(R.id.locked_player_view)

        isControlsLocked = false

        configureInsets(playerControls)
        configureInsets(lockedControls)

        if (appPreferences.getValue(appPreferences.playerGestures)) {
            playerGestureHelper =
                PlayerGestureHelper(
                    appPreferences,
                    this,
                    binding.playerView,
                    getSystemService(AUDIO_SERVICE) as AudioManager,
                )
        }

        binding.playerView.findViewById<View>(R.id.back_button).setOnClickListener {
            finishPlayback()
        }

        val videoNameTextView = binding.playerView.findViewById<TextView>(R.id.video_name)

        val audioButton = binding.playerView.findViewById<ImageButton>(R.id.btn_audio_track)
        val subtitleButton = binding.playerView.findViewById<ImageButton>(R.id.btn_subtitle)
        val speedButton = binding.playerView.findViewById<ImageButton>(R.id.btn_speed)
        val bitrateButton = binding.playerView.findViewById<ImageButton>(R.id.btn_bitrate)
        val bitrateSpace = binding.playerView.findViewById<Space>(R.id.space_bitrate)
        skipSegmentButton = binding.playerView.findViewById(R.id.btn_skip_segment)
        val pipButton = binding.playerView.findViewById<ImageButton>(R.id.btn_pip)
        val lockButton = binding.playerView.findViewById<ImageButton>(R.id.btn_lockview)
        val unlockButton = binding.playerView.findViewById<ImageButton>(R.id.btn_unlock)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { uiState ->
                        Timber.d("$uiState")
                        uiState.apply {
                            // Title
                            videoNameTextView.text = currentItemTitle

                            // Media segment
                            currentSegment?.let { segment ->
                                // Skip Button - text
                                skipSegmentButton.text = getString(currentSkipButtonStringRes)
                                // Skip Button - visibility
                                skipSegmentButton.isVisible = !isInPictureInPictureMode
                                if (skipSegmentButton.isVisible) {
                                    skipButtonTimeoutExpired = false
                                    handler.removeCallbacks(skipButtonTimeout)
                                    handler.postDelayed(
                                        skipButtonTimeout,
                                        viewModel.segmentsSkipButtonDuration * 1000,
                                    )
                                }
                                // Skip Button - onClick
                                skipSegmentButton.setOnClickListener {
                                    viewModel.skipSegment(segment)
                                    skipSegmentButton.isVisible = false
                                }
                            } ?: run { skipSegmentButton.isVisible = false }

                            binding.playerView.setControllerVisibilityListener(
                                PlayerView.ControllerVisibilityListener { visibility ->
                                    if (skipButtonTimeoutExpired && currentSegment != null) {
                                        skipSegmentButton.visibility = visibility
                                    }
                                },
                            )

                            // Trickplay
                            previewScrubListener?.let { it.currentTrickplay = currentTrickplay }

                            playerGestureHelper?.let { it.currentTrickplay = currentTrickplay }

                            // Chapters
                            val playerControlView =
                                findViewById<PlayerControlView>(R.id.exo_controller)
                            if (currentChapters.isNotEmpty()) {
                                val numOfChapters = currentChapters.size
                                playerControlView.setExtraAdGroupMarkers(
                                    LongArray(numOfChapters) { index ->
                                        currentChapters[index].startPosition
                                    },
                                    BooleanArray(numOfChapters) { false },
                                )
                            } else {
                                playerControlView.setExtraAdGroupMarkers(null, null)
                            }

                            // Bitrate visibility for remote vs local items
                            bitrateButton.isVisible = !isLocal
                            bitrateSpace.isVisible = !isLocal

                            // Subtitle offset indicator & overlay text
                            subtitleButton.imageTintList =
                                ColorStateList.valueOf(
                                    if (subtitleOffsetMs != 0L) 0xFF64B5F6.toInt() else Color.WHITE,
                                )
                            binding.subtitleOffsetValue.text =
                                getString(
                                    PlayerR.string.subtitle_offset_value,
                                    formatSubtitleOffset(subtitleOffsetMs),
                                )

                            // File Loaded
                            if (fileLoaded) {
                                audioButton.isEnabled = true
                                audioButton.imageAlpha = 255
                                lockButton.isEnabled = true
                                lockButton.imageAlpha = 255
                                subtitleButton.isEnabled = true
                                subtitleButton.imageAlpha = 255
                                speedButton.isEnabled = true
                                speedButton.imageAlpha = 255
                                bitrateButton.isEnabled = true
                                bitrateButton.imageAlpha = 255
                                pipButton.isEnabled = true
                                pipButton.imageAlpha = 255
                            }
                        }
                    }
                }

                launch {
                    viewModel.eventsChannelFlow.collect { event ->
                        when (event) {
                            is PlayerEvents.NavigateBack -> finishPlayback()
                            is PlayerEvents.IsPlayingChanged -> {
                                if (event.isPlaying) {
                                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                } else {
                                    window.clearFlags(
                                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                                    )
                                }

                                if (appPreferences.getValue(appPreferences.playerPipGesture)) {
                                    try {
                                        setPictureInPictureParams(pipParams(event.isPlaying))
                                    } catch (_: IllegalArgumentException) {}
                                }
                            }
                            is PlayerEvents.SubtitleOffsetRestored -> {
                                Toast.makeText(
                                        this@PlayerActivity,
                                        getString(
                                            PlayerR.string.subtitle_offset_restored,
                                            formatSubtitleOffset(event.offsetMs),
                                        ),
                                        Toast.LENGTH_SHORT,
                                    )
                                    .show()
                            }
                            is PlayerEvents.ShowMessage -> {
                                Toast.makeText(
                                        this@PlayerActivity,
                                        getString(event.messageResId),
                                        Toast.LENGTH_SHORT,
                                    )
                                    .show()
                            }
                        }
                    }
                }

                launch {
                    while (true) {
                        viewModel.updatePlaybackProgress()
                        delay(5000L)
                    }
                }

                if (
                    appPreferences.getValue(appPreferences.playerMediaSegmentsSkipButton) ||
                        appPreferences.getValue(appPreferences.playerMediaSegmentsAutoSkip)
                ) {
                    launch {
                        while (true) {
                            viewModel.updateCurrentSegment()
                            delay(1000L)
                        }
                    }
                }
            }
        }

        audioButton.isEnabled = false
        audioButton.imageAlpha = 75

        lockButton.isEnabled = false
        lockButton.imageAlpha = 75

        subtitleButton.isEnabled = false
        subtitleButton.imageAlpha = 75

        speedButton.isEnabled = false
        speedButton.imageAlpha = 75

        bitrateButton.isEnabled = false
        bitrateButton.imageAlpha = 75

        if (isPipSupported) {
            pipButton.isEnabled = false
            pipButton.imageAlpha = 75
        } else {
            val pipSpace = binding.playerView.findViewById<Space>(R.id.space_pip)
            pipButton.isVisible = false
            pipSpace.isVisible = false
        }

        audioButton.setOnClickListener {
            TrackSelectionDialogFragment(C.TRACK_TYPE_AUDIO, viewModel)
                .show(supportFragmentManager, "trackselectiondialog")
        }

        val exoPlayerControlView = findViewById<FrameLayout>(R.id.player_controls)
        val lockedLayout = findViewById<FrameLayout>(R.id.locked_player_view)

        lockButton.setOnClickListener {
            exitSubtitleOffsetMode()
            exoPlayerControlView.visibility = View.GONE
            lockedLayout.visibility = View.VISIBLE
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
            isControlsLocked = true
        }

        unlockButton.setOnClickListener {
            exoPlayerControlView.visibility = View.VISIBLE
            lockedLayout.visibility = View.GONE
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            isControlsLocked = false
        }

        subtitleButton.setOnClickListener {
            TrackSelectionDialogFragment(C.TRACK_TYPE_TEXT, viewModel)
                .show(supportFragmentManager, "trackselectiondialog")
        }

        subtitleButton.setOnLongClickListener { view ->
            if (!isControlsLocked && viewModel.uiState.value.fileLoaded) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                enterSubtitleOffsetMode()
                true
            } else {
                false
            }
        }

        setupSubtitleOffsetControls()

        speedButton.setOnClickListener {
            SpeedSelectionDialogFragment(viewModel)
                .show(supportFragmentManager, "speedselectiondialog")
        }

        bitrateButton.setOnClickListener {
            BitrateSelectionDialogFragment(viewModel)
                .show(supportFragmentManager, "bitrateselectiondialog")
        }

        pipButton.setOnClickListener { pictureInPicture() }

        // Set marker color
        val timeBar = binding.playerView.findViewById<DefaultTimeBar>(R.id.exo_progress)
        timeBar.setAdMarkerColor(Color.WHITE)

        if (appPreferences.getValue(appPreferences.playerTrickplay)) {
            val imagePreview = binding.playerView.findViewById<ImageView>(R.id.image_preview)
            previewScrubListener = PreviewScrubListener(imagePreview, timeBar, viewModel.player)

            timeBar.addListener(previewScrubListener!!)
        }

        viewModel.initializePlayer(
            itemId = itemId,
            itemKind = itemKind ?: "",
            startFromBeginning = startFromBeginning,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
        )
        hideSystemUI()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        val extras = intent.extras!!
        val itemId = UUID.fromString(extras.getString("itemId"))
        val itemKind = extras.getString("itemKind")
        val startFromBeginning = extras.getBoolean("startFromBeginning")
        val audioStreamIndex =
            if (extras.containsKey("audioStreamIndex")) extras.getInt("audioStreamIndex") else null
        val subtitleStreamIndex =
            if (extras.containsKey("subtitleStreamIndex")) {
                extras.getInt("subtitleStreamIndex")
            } else {
                null
            }

        exitSubtitleOffsetMode()
        viewModel.initializePlayer(
            itemId = itemId,
            itemKind = itemKind ?: "",
            startFromBeginning = startFromBeginning,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
        )
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                appPreferences.getValue(appPreferences.playerPipGesture) &&
                viewModel.player.isPlaying &&
                !isControlsLocked
        ) {
            pictureInPicture()
        }
    }

    private fun finishPlayback() {
        exitSubtitleOffsetMode()
        try {
            viewModel.player.clearVideoSurfaceView(
                binding.playerView.videoSurfaceView as SurfaceView,
            )
        } catch (e: Exception) {
            Timber.e(e)
        }
        handler.removeCallbacks(skipButtonTimeout)
        handler.removeCallbacks(subtitleOffsetTimeout)
        finish()
    }

    override fun onPause() {
        exitSubtitleOffsetMode()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(subtitleOffsetTimeout)
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSubtitleOffsetControls() {
        binding.subtitleOffsetMinus.setOnClickListener {
            viewModel.adjustSubtitleOffsetMs(-PlayerViewModel.SUBTITLE_OFFSET_STEP_MS)
            scheduleSubtitleOffsetTimeout()
        }
        binding.subtitleOffsetPlus.setOnClickListener {
            viewModel.adjustSubtitleOffsetMs(PlayerViewModel.SUBTITLE_OFFSET_STEP_MS)
            scheduleSubtitleOffsetTimeout()
        }
        binding.subtitleOffsetReset.setOnClickListener {
            viewModel.resetSubtitleOffset()
            scheduleSubtitleOffsetTimeout()
        }
        binding.subtitleOffsetDone.setOnClickListener { exitSubtitleOffsetMode() }

        val density = resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val pxPerStep = 18f * density
        val zeroSnapThresholdPx = 12f * density

        var downX = 0f
        var startOffsetMs = 0L
        var lastSteppedOffsetMs = 0L
        var isDragging = false
        var isSnappedToZero = false
        var zeroSnapAnchorX = 0f

        binding.subtitleOffsetScrim.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(subtitleOffsetTimeout)
                    downX = event.x
                    startOffsetMs = viewModel.uiState.value.subtitleOffsetMs
                    lastSteppedOffsetMs = startOffsetMs
                    isDragging = false
                    isSnappedToZero = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    if (!isDragging && abs(dx) > touchSlop) {
                        isDragging = true
                        downX = event.x
                        startOffsetMs = viewModel.uiState.value.subtitleOffsetMs
                        lastSteppedOffsetMs = startOffsetMs
                    }
                    if (isDragging) {
                        val candidateOffsetMs =
                            if (isSnappedToZero) {
                                if (abs(event.x - zeroSnapAnchorX) < zeroSnapThresholdPx) {
                                    0L
                                } else {
                                    isSnappedToZero = false
                                    downX = event.x
                                    startOffsetMs = 0L
                                    0L
                                }
                            } else {
                                val steps = ((event.x - downX) / pxPerStep).roundToLong()
                                val stepped =
                                    (startOffsetMs +
                                            steps * PlayerViewModel.SUBTITLE_OFFSET_STEP_MS)
                                        .coerceIn(
                                            PlayerViewModel.MIN_SUBTITLE_OFFSET_MS,
                                            PlayerViewModel.MAX_SUBTITLE_OFFSET_MS,
                                        )
                                val crossedZero =
                                    (lastSteppedOffsetMs < 0L && stepped >= 0L) ||
                                        (lastSteppedOffsetMs > 0L && stepped <= 0L)
                                if (crossedZero) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    isSnappedToZero = true
                                    zeroSnapAnchorX = event.x
                                    0L
                                } else {
                                    stepped
                                }
                            }

                        if (candidateOffsetMs != lastSteppedOffsetMs) {
                            lastSteppedOffsetMs = candidateOffsetMs
                            viewModel.previewSubtitleOffsetMs(candidateOffsetMs)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        viewModel.commitSubtitleOffsetMs(lastSteppedOffsetMs)
                        scheduleSubtitleOffsetTimeout()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        exitSubtitleOffsetMode()
                    } else {
                        scheduleSubtitleOffsetTimeout()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun enterSubtitleOffsetMode() {
        binding.playerView.hideController()
        binding.subtitleOffsetValue.text =
            getString(
                PlayerR.string.subtitle_offset_value,
                formatSubtitleOffset(viewModel.uiState.value.subtitleOffsetMs),
            )
        binding.subtitleOffsetScrim.isVisible = true
        binding.subtitleOffsetOverlay.isVisible = true
        scheduleSubtitleOffsetTimeout()
    }

    private fun exitSubtitleOffsetMode() {
        handler.removeCallbacks(subtitleOffsetTimeout)
        if (::binding.isInitialized) {
            binding.subtitleOffsetScrim.isVisible = false
            binding.subtitleOffsetOverlay.isVisible = false
        }
    }

    private fun scheduleSubtitleOffsetTimeout() {
        handler.removeCallbacks(subtitleOffsetTimeout)
        handler.postDelayed(subtitleOffsetTimeout, 4000L)
    }

    private fun formatSubtitleOffset(offsetMs: Long): String {
        return if (offsetMs == 0L) {
            "0.0s"
        } else {
            String.format(Locale.US, "%+.1fs", offsetMs / 1000.0)
        }
    }

    private fun pipParams(
        enableAutoEnter: Boolean = viewModel.player.isPlaying,
    ): PictureInPictureParams {
        val displayAspectRatio = Rational(binding.playerView.width, binding.playerView.height)

        val aspectRatio =
            binding.playerView.player?.videoSize?.let {
                Rational(
                    it.width.coerceAtMost((it.height * 2.39f).toInt()),
                    it.height.coerceAtMost((it.width * 2.39f).toInt()),
                )
            }

        val sourceRectHint =
            if (displayAspectRatio < aspectRatio!!) {
                val space =
                    ((binding.playerView.height -
                            (binding.playerView.width.toFloat() / aspectRatio.toFloat())) / 2)
                        .toInt()
                Rect(
                    0,
                    space,
                    binding.playerView.width,
                    (binding.playerView.width.toFloat() / aspectRatio.toFloat()).toInt() + space,
                )
            } else {
                val space =
                    ((binding.playerView.width -
                            (binding.playerView.height.toFloat() * aspectRatio.toFloat())) / 2)
                        .toInt()
                Rect(
                    space,
                    0,
                    (binding.playerView.height.toFloat() * aspectRatio.toFloat()).toInt() + space,
                    binding.playerView.height,
                )
            }

        val builder =
            PictureInPictureParams.Builder()
                .setAspectRatio(aspectRatio)
                .setSourceRectHint(sourceRectHint)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(enableAutoEnter)
        }

        return builder.build()
    }

    private fun pictureInPicture() {
        if (!isPipSupported) {
            return
        }

        try {
            enterPictureInPictureMode(pipParams())
        } catch (_: IllegalArgumentException) {}
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        viewModel.isInPictureInPictureMode = isInPictureInPictureMode
        when (isInPictureInPictureMode) {
            true -> {
                exitSubtitleOffsetMode()
                binding.playerView.useController = false
                skipSegmentButton.isVisible = false

                wasZoom = playerGestureHelper?.isZoomEnabled == true
                playerGestureHelper?.updateZoomMode(false)

                // Brightness mode Auto
                window.attributes =
                    window.attributes.apply {
                        screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
            }

            false -> {
                binding.playerView.useController = true
                playerGestureHelper?.updateZoomMode(wasZoom)

                // Override auto brightness
                if (
                    appPreferences.getValue(appPreferences.playerGesturesVB) &&
                        appPreferences.getValue(appPreferences.playerGesturesBrightnessRemember)
                ) {
                    window.attributes =
                        window.attributes.apply {
                            screenBrightness =
                                appPreferences.getValue(appPreferences.playerBrightness)
                        }
                }
            }
        }
    }
}
