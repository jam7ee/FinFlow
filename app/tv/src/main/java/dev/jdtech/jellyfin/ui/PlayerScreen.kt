package dev.jdtech.jellyfin.ui

import android.view.KeyEvent
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.player.local.R as PlayerLocalR
import dev.jdtech.jellyfin.player.local.domain.getTrackNames
import dev.jdtech.jellyfin.player.local.presentation.PlayerEvents
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerControlsLayout
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerMediaButton
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerMediaTitle
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerOverlay
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerSeeker
import dev.jdtech.jellyfin.ui.components.player.VideoPlayerState
import dev.jdtech.jellyfin.ui.components.player.rememberVideoPlayerState
import dev.jdtech.jellyfin.ui.dialogs.TvSelectionDialog
import dev.jdtech.jellyfin.ui.dialogs.TvSelectionOption
import dev.jdtech.jellyfin.ui.dialogs.TvSubtitleOffsetBar
import dev.jdtech.jellyfin.ui.dialogs.formatSubtitleOffset
import dev.jdtech.jellyfin.utils.ObserveAsEvents
import java.util.Locale
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TvPlayerDialog {
    AUDIO,
    SUBTITLE,
    BITRATE,
    SPEED,
}

private const val SEEK_INCREMENT_MS = 10_000L

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    itemId: UUID,
    itemKind: String,
    startFromBeginning: Boolean,
    navigateBack: () -> Unit,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()

    val context = LocalContext.current
    val currentView = LocalView.current

    // Keep the screen on while player is shown
    DisposableEffect(Unit) {
        currentView.keepScreenOn = true
        onDispose { currentView.keepScreenOn = false }
    }

    var lifecycle by remember { mutableStateOf(Lifecycle.Event.ON_CREATE) }
    var mediaSession by remember { mutableStateOf<MediaSession?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            lifecycle = event

            when (lifecycle) {
                Lifecycle.Event.ON_STOP -> {
                    mediaSession?.release()
                    mediaSession = null
                }

                Lifecycle.Event.ON_START -> {
                    if (mediaSession == null) {
                        mediaSession = MediaSession.Builder(context, viewModel.player).build()
                    }
                }

                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mediaSession?.release()
            mediaSession = null
        }
    }

    val videoPlayerState = rememberVideoPlayerState(hideSeconds = 4)

    var currentPosition by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(viewModel.player.isPlaying) }
    var playWhenReady by remember { mutableStateOf(viewModel.player.playWhenReady) }
    var isBuffering by remember {
        mutableStateOf(viewModel.player.playbackState == Player.STATE_BUFFERING)
    }
    var activeDialog by remember { mutableStateOf<TvPlayerDialog?>(null) }
    var showSubtitleOffsetBar by remember { mutableStateOf(false) }
    var hasInitialized by remember { mutableStateOf(false) }

    val coroutineScope = rememberCoroutineScope()
    var pendingSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    var scrubOriginMs by remember { mutableStateOf<Long?>(null) }
    var accumulatedTapDeltaMs by remember { mutableLongStateOf(0L) }
    var isLongPressSeeking by remember { mutableStateOf(false) }
    var seekFeedbackIsForward by remember { mutableStateOf(true) }
    var seekFeedbackLabel by remember { mutableStateOf<String?>(null) }
    var seekCommitJob by remember { mutableStateOf<Job?>(null) }
    var seekHudClearJob by remember { mutableStateOf<Job?>(null) }

    val rootFocusRequester = remember { FocusRequester() }
    val controlsFocusRequester = remember { FocusRequester() }

    ObserveAsEvents(viewModel.eventsChannelFlow) { event ->
        when (event) {
            is PlayerEvents.NavigateBack -> navigateBack()
            is PlayerEvents.SubtitleOffsetRestored -> {
                Toast.makeText(
                        context,
                        context.getString(
                            PlayerLocalR.string.subtitle_offset_restored,
                            formatSubtitleOffset(event.offsetMs),
                        ),
                        Toast.LENGTH_SHORT,
                    )
                    .show()
            }
            is PlayerEvents.ShowMessage -> {
                Toast.makeText(context, event.messageResId, Toast.LENGTH_SHORT).show()
            }
            is PlayerEvents.IsPlayingChanged -> {
                isPlaying = event.isPlaying
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(300)
            currentPosition = viewModel.player.currentPosition
            isPlaying = viewModel.player.isPlaying
            playWhenReady = viewModel.player.playWhenReady
            isBuffering = viewModel.player.playbackState == Player.STATE_BUFFERING
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5000L)
            viewModel.updatePlaybackProgress()
        }
    }

    LaunchedEffect(Unit) {
        if (viewModel.segmentsSkipButton || viewModel.segmentsAutoSkip) {
            while (true) {
                viewModel.updateCurrentSegment()
                delay(1000L)
            }
        }
    }

    LaunchedEffect(activeDialog) {
        if (activeDialog != null) {
            videoPlayerState.showControls(seconds = Int.MAX_VALUE)
        } else if (!showSubtitleOffsetBar && videoPlayerState.controlsVisible && playWhenReady) {
            videoPlayerState.showControls()
        }
    }

    LaunchedEffect(videoPlayerState.controlsVisible, activeDialog, showSubtitleOffsetBar) {
        if (!videoPlayerState.controlsVisible && activeDialog == null && !showSubtitleOffsetBar) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    fun clearPendingSeekPreview() {
        seekCommitJob?.cancel()
        seekHudClearJob?.cancel()
        pendingSeekTargetMs = null
        scrubOriginMs = null
        accumulatedTapDeltaMs = 0L
        isLongPressSeeking = false
        seekFeedbackLabel = null
    }

    fun getClampedDuration(): Long {
        return viewModel.player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
    }

    fun commitPendingSeek() {
        val target = pendingSeekTargetMs ?: return
        viewModel.player.seekTo(target)
        currentPosition = target
        scrubOriginMs = null
        seekHudClearJob?.cancel()
        seekHudClearJob = coroutineScope.launch {
            delay(850)
            seekFeedbackLabel = null
            pendingSeekTargetMs = null
            accumulatedTapDeltaMs = 0L
        }
    }

    fun handleTapSeek(direction: Int) {
        seekCommitJob?.cancel()
        seekHudClearJob?.cancel()
        scrubOriginMs = null
        val duration = getClampedDuration()
        val basePos = pendingSeekTargetMs ?: viewModel.player.currentPosition.coerceAtLeast(0L)
        val delta = direction * SEEK_INCREMENT_MS
        val nextTarget =
            if (duration > 0L) {
                (basePos + delta).coerceIn(0L, duration)
            } else {
                (basePos + delta).coerceAtLeast(0L)
            }
        accumulatedTapDeltaMs += delta
        pendingSeekTargetMs = nextTarget
        seekFeedbackIsForward = accumulatedTapDeltaMs >= 0L
        val deltaSec = accumulatedTapDeltaMs / 1000L
        seekFeedbackLabel = if (deltaSec >= 0L) "+${deltaSec}s" else "${deltaSec}s"
        seekCommitJob = coroutineScope.launch {
            delay(350)
            commitPendingSeek()
        }
    }

    fun handleHoldScrub(direction: Int, repeatCount: Int) {
        seekCommitJob?.cancel()
        seekHudClearJob?.cancel()
        val duration = getClampedDuration()
        val basePos = pendingSeekTargetMs ?: viewModel.player.currentPosition.coerceAtLeast(0L)
        if (!isLongPressSeeking) {
            scrubOriginMs = basePos
        }
        isLongPressSeeking = true
        accumulatedTapDeltaMs = 0L
        val stepMs =
            when {
                repeatCount <= 10 -> 5_000L
                repeatCount <= 25 -> 15_000L
                else -> 30_000L
            }
        val nextTarget =
            if (duration > 0L) {
                (basePos + direction * stepMs).coerceIn(0L, duration)
            } else {
                (basePos + direction * stepMs).coerceAtLeast(0L)
            }
        pendingSeekTargetMs = nextTarget
        seekFeedbackIsForward = direction > 0
        val origin = scrubOriginMs ?: basePos
        seekFeedbackLabel = formatSignedDelta(nextTarget - origin)
    }

    BackHandler {
        when {
            activeDialog != null -> activeDialog = null
            showSubtitleOffsetBar -> showSubtitleOffsetBar = false
            pendingSeekTargetMs != null && !videoPlayerState.controlsVisible ->
                clearPendingSeekPreview()
            videoPlayerState.controlsVisible -> videoPlayerState.hideControls()
            else -> navigateBack()
        }
    }

    // Media Segments
    val segment = uiState.currentSegment
    if (
        segment != null &&
            !videoPlayerState.controlsVisible &&
            activeDialog == null &&
            !showSubtitleOffsetBar
    ) {
        val skipButtonFocusRequester = remember { FocusRequester() }

        SkipButton(
            stringRes = uiState.currentSkipButtonStringRes,
            onClick = { viewModel.skipSegment(segment) },
            skipButtonFocusRequester = skipButtonFocusRequester,
        )

        LaunchedEffect(videoPlayerState.controlsVisible) {
            if (!videoPlayerState.controlsVisible) {
                runCatching { skipButtonFocusRequester.requestFocus() }
            }
        }
    }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .focusRequester(rootFocusRequester)
                .onKeyEvent { keyEvent ->
                    if (
                        videoPlayerState.controlsVisible ||
                            activeDialog != null ||
                            showSubtitleOffsetBar
                    ) {
                        return@onKeyEvent false
                    }
                    val native = keyEvent.nativeKeyEvent
                    val keyCode = native.keyCode
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT,
                        KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT -> {
                            val direction =
                                if (
                                    keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                                        keyCode == KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT
                                ) {
                                    -1
                                } else {
                                    1
                                }
                            when (native.action) {
                                KeyEvent.ACTION_DOWN -> {
                                    if (native.repeatCount == 0) {
                                        isLongPressSeeking = false
                                    } else {
                                        handleHoldScrub(direction, native.repeatCount)
                                    }
                                    true
                                }
                                KeyEvent.ACTION_UP -> {
                                    if (isLongPressSeeking) {
                                        isLongPressSeeking = false
                                        commitPendingSeek()
                                    } else {
                                        handleTapSeek(direction)
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_MENU -> {
                            when (native.action) {
                                KeyEvent.ACTION_DOWN -> true
                                KeyEvent.ACTION_UP -> {
                                    videoPlayerState.showControls()
                                    true
                                }
                                else -> false
                            }
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            when (native.action) {
                                KeyEvent.ACTION_DOWN -> true
                                KeyEvent.ACTION_UP -> {
                                    if (viewModel.player.isPlaying) {
                                        viewModel.player.pause()
                                    } else {
                                        viewModel.player.play()
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        else -> false
                    }
                }
                .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).also { playerView ->
                    playerView.player = viewModel.player
                    playerView.useController = false
                    playerView.subtitleView?.setBottomPaddingFraction(0.08f)
                    if (!hasInitialized) {
                        hasInitialized = true
                        viewModel.initializePlayer(
                            itemId = itemId,
                            itemKind = itemKind,
                            startFromBeginning = startFromBeginning,
                        )
                    }
                    playerView.setBackgroundColor(
                        ctx.resources.getColor(android.R.color.black, ctx.theme),
                    )
                }
            },
            update = { playerView ->
                when (lifecycle) {
                    Lifecycle.Event.ON_PAUSE -> {
                        playerView.onPause()
                        playerView.player?.pause()
                    }

                    Lifecycle.Event.ON_RESUME -> {
                        playerView.onResume()
                    }

                    else -> Unit
                }
            },
            onRelease = { playerView ->
                runCatching {
                    (playerView.videoSurfaceView as? SurfaceView)?.let {
                        viewModel.player.clearVideoSurfaceView(it)
                    }
                }
                playerView.player = null
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (
            isBuffering &&
                !videoPlayerState.controlsVisible &&
                activeDialog == null &&
                !showSubtitleOffsetBar &&
                pendingSeekTargetMs == null
        ) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).zIndex(1f),
            )
        }

        AnimatedVisibility(
            visible = seekFeedbackLabel != null && pendingSeekTargetMs != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).zIndex(2f),
        ) {
            val label = seekFeedbackLabel
            val targetMs = pendingSeekTargetMs
            if (label != null && targetMs != null) {
                val durationMs = getClampedDuration()
                val progressFraction =
                    if (durationMs > 0L) {
                        (targetMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                val timeDisplay =
                    if (durationMs > 0L) {
                        val currentText = formatPlaybackTimestamp(targetMs)
                        val totalText = formatPlaybackTimestamp(durationMs)
                        "$currentText / $totalText"
                    } else {
                        formatPlaybackTimestamp(targetMs)
                    }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                    modifier =
                        Modifier.background(
                                color = Color(0xD914161B),
                                shape = RoundedCornerShape(16.dp),
                            )
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                    ) {
                        Icon(
                            painter =
                                painterResource(
                                    id =
                                        if (seekFeedbackIsForward) CoreR.drawable.ic_fast_forward
                                        else CoreR.drawable.ic_rewind,
                                ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.width(MaterialTheme.spacings.small))
                        Text(
                            text = timeDisplay,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }
                    if (durationMs > 0L) {
                        Box(
                            modifier =
                                Modifier.width(240.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color.White.copy(alpha = 0.25f)),
                        ) {
                            Box(
                                modifier =
                                    Modifier.fillMaxWidth(progressFraction)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White),
                            )
                        }
                    }
                }
            }
        }

        VideoPlayerOverlay(
            modifier = Modifier.align(Alignment.BottomCenter),
            focusRequester = controlsFocusRequester,
            state = videoPlayerState,
            isPlaying = isPlaying,
            playWhenReady = playWhenReady,
            controls = {
                VideoPlayerControls(
                    title = uiState.currentItemTitle,
                    isPlaying = playWhenReady,
                    contentCurrentPosition = currentPosition,
                    player = viewModel.player,
                    state = videoPlayerState,
                    focusRequester = controlsFocusRequester,
                    isLocal = uiState.isLocal,
                    onOpenAudioDialog = { activeDialog = TvPlayerDialog.AUDIO },
                    onOpenSubtitleDialog = { activeDialog = TvPlayerDialog.SUBTITLE },
                    onOpenBitrateDialog = { activeDialog = TvPlayerDialog.BITRATE },
                    onOpenSpeedDialog = { activeDialog = TvPlayerDialog.SPEED },
                )
            },
        )

        if (showSubtitleOffsetBar) {
            TvSubtitleOffsetBar(
                offsetMs = uiState.subtitleOffsetMs,
                onAdjust = { deltaMs -> viewModel.adjustSubtitleOffsetMs(deltaMs) },
                onReset = { viewModel.resetSubtitleOffset() },
                onDismiss = { showSubtitleOffsetBar = false },
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = MaterialTheme.spacings.large)
                        .zIndex(3f),
            )
        }

        when (activeDialog) {
            TvPlayerDialog.AUDIO -> {
                if (
                    viewModel.isCurrentItemTranscoding() &&
                        viewModel.getCurrentAudioStreams().isNotEmpty()
                ) {
                    val audioStreams = viewModel.getCurrentAudioStreams()
                    val selectedIndex = viewModel.getSelectedAudioStreamIndex()
                    TvSelectionDialog(
                        title = stringResource(PlayerLocalR.string.select_audio_track),
                        options =
                            audioStreams.map { stream ->
                                TvSelectionOption(
                                    label = stream.displayTitle,
                                    selected = stream.index == selectedIndex,
                                )
                            },
                        onSelect = { which ->
                            audioStreams.getOrNull(which)?.let { stream ->
                                viewModel.selectTranscodeAudioStream(stream.index)
                            }
                            activeDialog = null
                        },
                        onDismiss = { activeDialog = null },
                    )
                } else {
                    val audioGroups =
                        viewModel.player.currentTracks.groups.filter {
                            it.type == C.TRACK_TYPE_AUDIO && it.isSupported
                        }
                    val trackNames = audioGroups.getTrackNames()
                    val audioFallbackPrefix = stringResource(CoreR.string.audio)
                    val options =
                        listOf(
                            TvSelectionOption(
                                label = stringResource(PlayerLocalR.string.none),
                                selected = !audioGroups.any { it.isSelected },
                            ),
                        ) +
                            audioGroups.mapIndexed { index, group ->
                                TvSelectionOption(
                                    label =
                                        trackNames[index].ifBlank {
                                            "$audioFallbackPrefix ${index + 1}"
                                        },
                                    selected = group.isSelected,
                                    enabled = group.isSupported,
                                )
                            }
                    TvSelectionDialog(
                        title = stringResource(PlayerLocalR.string.select_audio_track),
                        options = options,
                        onSelect = { which ->
                            viewModel.switchToTrack(C.TRACK_TYPE_AUDIO, which - 1)
                            activeDialog = null
                        },
                        onDismiss = { activeDialog = null },
                    )
                }
            }

            TvPlayerDialog.SUBTITLE -> {
                val textGroups =
                    viewModel.player.currentTracks.groups.filter {
                        it.type == C.TRACK_TYPE_TEXT && it.isSupported
                    }
                val trackNames = textGroups.getTrackNames()
                val subtitleFallbackPrefix = stringResource(CoreR.string.subtitle)
                val options =
                    listOf(
                        TvSelectionOption(
                            label = stringResource(PlayerLocalR.string.none),
                            selected = !textGroups.any { it.isSelected },
                        ),
                    ) +
                        textGroups.mapIndexed { index, group ->
                            TvSelectionOption(
                                label =
                                    trackNames[index].ifBlank {
                                        "$subtitleFallbackPrefix ${index + 1}"
                                    },
                                selected = group.isSelected,
                                enabled = group.isSupported,
                            )
                        }
                TvSelectionDialog(
                    title = stringResource(PlayerLocalR.string.select_subtitle_track),
                    options = options,
                    headerContent = {
                        OutlinedButton(
                            onClick = {
                                activeDialog = null
                                videoPlayerState.hideControls()
                                showSubtitleOffsetBar = true
                            },
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        PlayerLocalR.string.subtitle_offset_value,
                                        formatSubtitleOffset(uiState.subtitleOffsetMs),
                                    ),
                            )
                        }
                    },
                    onSelect = { which ->
                        viewModel.switchToTrack(C.TRACK_TYPE_TEXT, which - 1)
                        activeDialog = null
                    },
                    onDismiss = { activeDialog = null },
                )
            }

            TvPlayerDialog.BITRATE -> {
                val sourceBitrate = uiState.sourceBitrate
                val originalLabel =
                    if (sourceBitrate != null && sourceBitrate > 0) {
                        val formatted =
                            if (sourceBitrate >= 1_000_000) {
                                String.format(Locale.US, "%.1f Mbps", sourceBitrate / 1_000_000.0)
                            } else {
                                "${sourceBitrate / 1_000} kbps"
                            }
                        stringResource(PlayerLocalR.string.bitrate_original_with_value, formatted)
                    } else {
                        stringResource(PlayerLocalR.string.player_bitrate_original)
                    }

                val bitrateTexts =
                    listOf(
                        originalLabel,
                        "40 Mbps",
                        "20 Mbps",
                        "12 Mbps",
                        "8 Mbps",
                        "4 Mbps",
                        "2 Mbps",
                        "1.5 Mbps",
                        "1 Mbps",
                    )
                val bitrateValues =
                    listOf(
                        0,
                        40_000_000,
                        20_000_000,
                        12_000_000,
                        8_000_000,
                        4_000_000,
                        2_000_000,
                        1_500_000,
                        1_000_000,
                    )
                val modeText =
                    stringResource(
                        if (uiState.isTranscoding) PlayerLocalR.string.bitrate_mode_transcode
                        else PlayerLocalR.string.bitrate_mode_direct,
                    )

                TvSelectionDialog(
                    title = "${stringResource(PlayerLocalR.string.select_bitrate)} ($modeText)",
                    options =
                        bitrateTexts.mapIndexed { index, label ->
                            TvSelectionOption(
                                label = label,
                                selected = bitrateValues[index] == viewModel.selectedBitrate,
                            )
                        },
                    onSelect = { which ->
                        viewModel.selectBitrate(bitrateValues[which])
                        activeDialog = null
                    },
                    onDismiss = { activeDialog = null },
                )
            }

            TvPlayerDialog.SPEED -> {
                val speedTexts = listOf("0.5x", "0.75x", "1x", "1.25x", "1.5x", "1.75x", "2x")
                val speedNumbers = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

                TvSelectionDialog(
                    title = stringResource(PlayerLocalR.string.select_playback_speed),
                    options =
                        speedTexts.mapIndexed { index, label ->
                            TvSelectionOption(
                                label = label,
                                selected = speedNumbers[index] == viewModel.playbackSpeed,
                            )
                        },
                    onSelect = { which ->
                        viewModel.selectSpeed(speedNumbers[which])
                        activeDialog = null
                    },
                    onDismiss = { activeDialog = null },
                )
            }

            null -> Unit
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayerControls(
    title: String,
    isPlaying: Boolean,
    contentCurrentPosition: Long,
    player: Player,
    state: VideoPlayerState,
    focusRequester: FocusRequester,
    isLocal: Boolean,
    onOpenAudioDialog: () -> Unit,
    onOpenSubtitleDialog: () -> Unit,
    onOpenBitrateDialog: () -> Unit,
    onOpenSpeedDialog: () -> Unit,
) {
    val onPlayPauseToggle = { shouldPlay: Boolean ->
        if (shouldPlay) {
            player.play()
        } else {
            player.pause()
        }
    }

    VideoPlayerControlsLayout(
        mediaTitle = { VideoPlayerMediaTitle(title = title, subtitle = null) },
        seeker = {
            VideoPlayerSeeker(
                focusRequester = focusRequester,
                state = state,
                isPlaying = isPlaying,
                onPlayPauseToggle = onPlayPauseToggle,
                onSeek = { ratio ->
                    val duration = player.duration
                    if (duration > 0L && duration != C.TIME_UNSET) {
                        player.seekTo(duration.times(ratio).toLong())
                    }
                },
                contentProgress = contentCurrentPosition.milliseconds,
                contentDuration =
                    if (player.duration > 0L && player.duration != C.TIME_UNSET) {
                        player.duration.milliseconds
                    } else {
                        0L.milliseconds
                    },
                hasPrevious = player.hasPreviousMediaItem(),
                hasNext = player.hasNextMediaItem(),
                onPrevious = { player.seekToPreviousMediaItem() },
                onNext = { player.seekToNextMediaItem() },
            )
        },
        mediaActions = {
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium)) {
                VideoPlayerMediaButton(
                    icon = painterResource(id = CoreR.drawable.ic_speaker),
                    state = state,
                    isPlaying = isPlaying,
                    onClick = onOpenAudioDialog,
                )
                VideoPlayerMediaButton(
                    icon = painterResource(id = CoreR.drawable.ic_closed_caption),
                    state = state,
                    isPlaying = isPlaying,
                    onClick = onOpenSubtitleDialog,
                )
                if (!isLocal) {
                    VideoPlayerMediaButton(
                        icon = painterResource(id = CoreR.drawable.ic_bitrate),
                        state = state,
                        isPlaying = isPlaying,
                        onClick = onOpenBitrateDialog,
                    )
                }
                VideoPlayerMediaButton(
                    icon = painterResource(id = CoreR.drawable.ic_speed_forward),
                    state = state,
                    isPlaying = isPlaying,
                    onClick = onOpenSpeedDialog,
                )
            }
        },
    )
}

@Composable
private fun SkipButton(
    stringRes: Int,
    onClick: () -> Unit,
    skipButtonFocusRequester: FocusRequester,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(MaterialTheme.spacings.large).zIndex(1f),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Button(
            onClick = onClick,
            modifier = Modifier.focusRequester(skipButtonFocusRequester),
            glow =
                ButtonDefaults.glow(
                    focusedGlow = Glow(elevationColor = Color.Gray, elevation = 20.dp),
                ),
        ) {
            Icon(
                painter = painterResource(id = CoreR.drawable.ic_skip_forward),
                contentDescription = null,
            )
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(text = stringResource(stringRes), color = Color.Black)
        }
    }
}

private fun formatPlaybackTimestamp(positionMs: Long): String {
    val totalSeconds = (positionMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private fun formatSignedDelta(deltaMs: Long): String {
    val sign = if (deltaMs >= 0L) "+" else "-"
    val totalSeconds = kotlin.math.abs(deltaMs) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes > 0L) {
        String.format(Locale.US, "%s%d:%02d", sign, minutes, seconds)
    } else {
        String.format(Locale.US, "%s%ds", sign, seconds)
    }
}
