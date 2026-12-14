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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.delay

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
    var activeDialog by remember { mutableStateOf<TvPlayerDialog?>(null) }
    var showSubtitleOffsetBar by remember { mutableStateOf(false) }
    var seekFeedbackText by remember { mutableStateOf<String?>(null) }
    var hasInitialized by remember { mutableStateOf(false) }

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
        }
    }

    LaunchedEffect(seekFeedbackText) {
        if (seekFeedbackText != null) {
            delay(1200)
            seekFeedbackText = null
        }
    }

    LaunchedEffect(activeDialog) {
        if (activeDialog != null) {
            videoPlayerState.showControls(seconds = Int.MAX_VALUE)
        } else if (!showSubtitleOffsetBar && videoPlayerState.controlsVisible && isPlaying) {
            videoPlayerState.showControls()
        }
    }

    LaunchedEffect(videoPlayerState.controlsVisible, activeDialog, showSubtitleOffsetBar) {
        if (!videoPlayerState.controlsVisible && activeDialog == null && !showSubtitleOffsetBar) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    BackHandler {
        when {
            activeDialog != null -> activeDialog = null
            showSubtitleOffsetBar -> showSubtitleOffsetBar = false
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

    fun seekRelative(deltaMs: Long) {
        val player = viewModel.player
        val duration = player.duration
        val current = player.currentPosition.coerceAtLeast(0L)
        val target =
            if (duration > 0L && duration != C.TIME_UNSET) {
                (current + deltaMs).coerceIn(0L, duration)
            } else {
                (current + deltaMs).coerceAtLeast(0L)
            }
        player.seekTo(target)
        currentPosition = target
        val formattedTarget = formatPlaybackTimestamp(target)
        seekFeedbackText =
            if (deltaMs < 0L) "-10s · $formattedTarget" else "+10s · $formattedTarget"
    }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .focusRequester(rootFocusRequester)
                .onKeyEvent { keyEvent ->
                    if (
                        videoPlayerState.controlsVisible ||
                            activeDialog != null ||
                            showSubtitleOffsetBar ||
                            keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_UP
                    ) {
                        return@onKeyEvent false
                    }
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT -> {
                            seekRelative(-SEEK_INCREMENT_MS)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT -> {
                            seekRelative(SEEK_INCREMENT_MS)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_MENU -> {
                            videoPlayerState.showControls()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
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

        AnimatedVisibility(
            visible = seekFeedbackText != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center).zIndex(2f),
        ) {
            seekFeedbackText?.let { feedback ->
                Box(
                    modifier =
                        Modifier.background(
                                color = Color(0xCC14161B),
                                shape = RoundedCornerShape(12.dp),
                            )
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                    )
                }
            }
        }

        VideoPlayerOverlay(
            modifier = Modifier.align(Alignment.BottomCenter),
            focusRequester = controlsFocusRequester,
            state = videoPlayerState,
            isPlaying = isPlaying,
            controls = {
                VideoPlayerControls(
                    title = uiState.currentItemTitle,
                    isPlaying = isPlaying,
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
                    val options =
                        listOf(
                            TvSelectionOption(
                                label = stringResource(PlayerLocalR.string.none),
                                selected = !audioGroups.any { it.isSelected },
                            ),
                        ) +
                            audioGroups.mapIndexed { index, group ->
                                TvSelectionOption(
                                    label = trackNames[index],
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
                val options =
                    listOf(
                        TvSelectionOption(
                            label = stringResource(PlayerLocalR.string.none),
                            selected = !textGroups.any { it.isSelected },
                        ),
                    ) +
                        textGroups.mapIndexed { index, group ->
                            TvSelectionOption(
                                label = trackNames[index],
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
