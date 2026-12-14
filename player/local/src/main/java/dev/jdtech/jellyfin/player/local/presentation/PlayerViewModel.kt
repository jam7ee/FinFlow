package dev.jdtech.jellyfin.player.local.presentation

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.models.FindroidSegment
import dev.jdtech.jellyfin.models.FindroidSegmentType
import dev.jdtech.jellyfin.models.TrackSelectionHelper
import dev.jdtech.jellyfin.network.NetworkTier
import dev.jdtech.jellyfin.network.ServerConnectionManager
import dev.jdtech.jellyfin.player.core.domain.models.PlayerAudioStream
import dev.jdtech.jellyfin.player.core.domain.models.PlayerChapter
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem
import dev.jdtech.jellyfin.player.core.domain.models.Trickplay
import dev.jdtech.jellyfin.player.local.R
import dev.jdtech.jellyfin.player.local.domain.PlaylistManager
import dev.jdtech.jellyfin.player.local.exoplayer.SubtitleOffsetTextRenderer
import dev.jdtech.jellyfin.player.local.mpv.MPVPlayer
import dev.jdtech.jellyfin.repository.JellyfinRepository
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.domain.Constants
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.math.ceil
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.PlayMethod
import timber.log.Timber

@HiltViewModel
@OptIn(UnstableApi::class)
class PlayerViewModel
@Inject
constructor(
    private val application: Application,
    private val playlistManager: PlaylistManager,
    private val repository: JellyfinRepository,
    private val appPreferences: AppPreferences,
    private val connectionManager: ServerConnectionManager,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel(), Player.Listener {
    val player: Player

    private val _uiState =
        MutableStateFlow(
            UiState(
                currentItemTitle = "",
                currentSegment = null,
                currentSkipButtonStringRes = R.string.player_controls_skip_intro,
                currentTrickplay = null,
                currentChapters = emptyList(),
                fileLoaded = false,
            ),
        )
    val uiState = _uiState.asStateFlow()

    private val eventsChannel = Channel<PlayerEvents>()
    val eventsChannelFlow = eventsChannel.receiveAsFlow()

    data class UiState(
        val currentItemTitle: String,
        val currentSegment: FindroidSegment?,
        val currentSkipButtonStringRes: Int,
        val currentTrickplay: Trickplay?,
        val currentChapters: List<PlayerChapter>,
        val fileLoaded: Boolean,
        val selectedBitrate: Int = 0,
        val sourceBitrate: Int? = null,
        val isTranscoding: Boolean = false,
        val isLocal: Boolean = false,
        val subtitleOffsetMs: Long = 0L,
    )

    private var items: MutableList<PlayerItem> = mutableListOf()

    private val trackSelector = DefaultTrackSelector(application)
    var playWhenReady = true
    private var currentMediaItemIndex = savedStateHandle["mediaItemIndex"] ?: 0
    private var playbackPosition: Long = savedStateHandle["position"] ?: 0
    private var currentMediaItemSegments: List<FindroidSegment> = emptyList()

    // Segments preferences
    var segmentsSkipButton: Boolean = false
    private var segmentsSkipButtonTypes: Set<String> = emptySet()
    var segmentsSkipButtonDuration: Long = 0L
    var segmentsAutoSkip: Boolean = false
    private var segmentsAutoSkipTypes: Set<String> = emptySet()
    private var segmentsAutoSkipMode: String = "always"

    var playbackSpeed: Float = 1f
    var selectedBitrate: Int = 0
    private var userOverrodeBitrate: Boolean = false
    private var activeBaseUrl: String = ""
    private var activeNetworkTier: NetworkTier? = null
    private var hasInitializedStream: Boolean = false
    private var reloadJob: Job? = null
    private var connectionObserverJob: Job? = null

    private val subtitleOffsetUs = AtomicLong(0L)
    private var subtitleOffsetRenderer: SubtitleOffsetTextRenderer? = null
    private var lastRestoredOffsetItemId: UUID? = null
    private var lastTransitionedItemId: UUID? = null
    private var appliedInitialAudioForItemId: UUID? = null
    private var appliedInitialSubForItemId: UUID? = null
    private var currentSelectedAudioStreamIndex: Int? = null
    private var currentSelectedSubtitleStreamIndex: Int? = null
    private var pendingExoSubtitleRefresh: Boolean = false
    private var droppedSubtitleNotifiedForItemId: UUID? = null

    var isInPictureInPictureMode: Boolean = false

    init {
        segmentsSkipButton = appPreferences.getValue(appPreferences.playerMediaSegmentsSkipButton)
        segmentsSkipButtonTypes =
            appPreferences.getValue(appPreferences.playerMediaSegmentsSkipButtonType)
        segmentsSkipButtonDuration =
            appPreferences.getValue(appPreferences.playerMediaSegmentsSkipButtonDuration)
        segmentsAutoSkip = appPreferences.getValue(appPreferences.playerMediaSegmentsAutoSkip)
        segmentsAutoSkipTypes =
            appPreferences.getValue(appPreferences.playerMediaSegmentsAutoSkipType)
        segmentsAutoSkipMode =
            appPreferences.getValue(appPreferences.playerMediaSegmentsAutoSkipMode)

        val audioAttributes =
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setUsage(C.USAGE_MEDIA)
                .build()

        trackSelector.setParameters(
            trackSelector
                .buildUponParameters()
                .setTunnelingEnabled(false)
                .setPreferredAudioLanguage(
                    appPreferences.getValue(appPreferences.preferredAudioLanguage),
                )
                .setPreferredTextLanguage(
                    appPreferences.getValue(appPreferences.preferredSubtitleLanguage),
                ),
        )

        val playerBackend = appPreferences.getValue(appPreferences.playerBackend)
        player =
            when (playerBackend) {
                "exoplayer" -> {
                    val renderersFactory =
                        object : DefaultRenderersFactory(application) {
                                override fun buildTextRenderers(
                                    context: Context,
                                    output: TextOutput,
                                    outputLooper: Looper,
                                    extensionRendererMode: Int,
                                    out: ArrayList<Renderer>,
                                ) {
                                    val offsetRenderer =
                                        SubtitleOffsetTextRenderer(output, outputLooper) {
                                            subtitleOffsetUs.get()
                                        }
                                    subtitleOffsetRenderer = offsetRenderer
                                    out.add(offsetRenderer)
                                    out.add(TextRenderer(output, outputLooper))
                                }
                            }
                            .setExtensionRendererMode(
                                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
                            )
                    val loadControl =
                        DefaultLoadControl.Builder()
                            .setPrioritizeTimeOverSizeThresholds(true)
                            .build()
                    ExoPlayer.Builder(application, renderersFactory)
                        .setAudioAttributes(audioAttributes, true)
                        .setTrackSelector(trackSelector)
                        .setLoadControl(loadControl)
                        .setSeekBackIncrementMs(
                            appPreferences.getValue(appPreferences.playerSeekBackInc),
                        )
                        .setSeekForwardIncrementMs(
                            appPreferences.getValue(appPreferences.playerSeekForwardInc),
                        )
                        .setPauseAtEndOfMediaItems(true)
                        .build()
                }
                "mpv" -> {
                    MPVPlayer.Builder(application)
                        .setAudioAttributes(audioAttributes, true)
                        .setTrackSelectionParameters(trackSelector.parameters)
                        .setSeekBackIncrementMs(
                            appPreferences.getValue(appPreferences.playerSeekBackInc),
                        )
                        .setSeekForwardIncrementMs(
                            appPreferences.getValue(appPreferences.playerSeekForwardInc),
                        )
                        .setPauseAtEndOfMediaItems(true)
                        .setVideoOutput(appPreferences.getValue(appPreferences.playerMpvVo))
                        .setAudioOutput(appPreferences.getValue(appPreferences.playerMpvAo))
                        .setHwDec(appPreferences.getValue(appPreferences.playerMpvHwdec))
                        .build()
                }

                else -> throw RuntimeException("$playerBackend is not a valid player backend")
            }
    }

    private fun bitrateForTier(tier: NetworkTier): Int {
        val raw =
            when (tier) {
                NetworkTier.LOCAL -> appPreferences.getValue(appPreferences.playerMaxBitrateLocal)
                NetworkTier.WIFI -> appPreferences.getValue(appPreferences.playerMaxBitrateWifi)
                NetworkTier.MOBILE -> appPreferences.getValue(appPreferences.playerMaxBitrateMobile)
            }
        return raw.toIntOrNull() ?: 0
    }

    private fun currentPlayerItem(): PlayerItem? {
        val currentId = player.currentMediaItem?.mediaId
        if (!currentId.isNullOrEmpty()) {
            items
                .firstOrNull { it.itemId.toString() == currentId }
                ?.let {
                    return it
                }
        }
        return items.getOrNull(player.currentMediaItemIndex)
    }

    fun initializePlayer(
        itemId: UUID,
        itemKind: String,
        startFromBeginning: Boolean,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
    ) {
        player.addListener(this)
        userOverrodeBitrate = false
        hasInitializedStream = false
        lastRestoredOffsetItemId = null
        lastTransitionedItemId = null
        appliedInitialAudioForItemId = null
        appliedInitialSubForItemId = null
        pendingExoSubtitleRefresh = false
        droppedSubtitleNotifiedForItemId = null
        currentSelectedAudioStreamIndex = audioStreamIndex
        currentSelectedSubtitleStreamIndex = subtitleStreamIndex

        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .setTrackTypeDisabled(
                    C.TRACK_TYPE_TEXT,
                    subtitleStreamIndex == AppPreferences.SUBTITLE_OFF,
                )
                .build()

        viewModelScope.launch {
            val initialTier = connectionManager.getCurrentNetworkTier()
            activeNetworkTier = initialTier
            activeBaseUrl = repository.getBaseUrl()
            selectedBitrate = bitrateForTier(initialTier)
            playlistManager.maxBitrate = selectedBitrate

            val startItem =
                try {
                    playlistManager.getInitialItem(
                        itemId = itemId,
                        itemKind = BaseItemKind.fromName(itemKind),
                        mediaSourceIndex = null,
                        startFromBeginning = startFromBeginning,
                        audioStreamIndex = audioStreamIndex,
                        subtitleStreamIndex = subtitleStreamIndex,
                    )
                } catch (e: Exception) {
                    Timber.e(e)
                    Toast.makeText(application, e.localizedMessage, Toast.LENGTH_LONG).show()
                    null
                }

            if (startItem == null) {
                Timber.e("No start item, stopping player initialization")
                return@launch
            }

            items = listOfNotNull(startItem).toMutableList()
            currentMediaItemIndex = items.indexOf(startItem)

            val mediaItems = mutableListOf<MediaItem>()
            try {
                for (item in items) {
                    mediaItems.add(item.toMediaItem())
                }
            } catch (e: Exception) {
                Timber.e(e)
            }

            val startPosition =
                if (playbackPosition == 0L) {
                    items.getOrNull(currentMediaItemIndex)?.playbackPosition ?: C.TIME_UNSET
                } else {
                    playbackPosition
                }

            val savedOffsetMs = appPreferences.getSubtitleOffsetMs(startItem.subtitleOffsetKey)
            applySubtitleOffsetInternal(offsetMs = savedOffsetMs, persist = false)

            player.setMediaItems(mediaItems, 0, startPosition)
            player.prepare()
            player.play()
            hasInitializedStream = true
            startObservingConnection()
        }
    }

    private fun startObservingConnection() {
        connectionObserverJob?.cancel()
        connectionObserverJob = viewModelScope.launch {
            connectionManager.snapshot.collect { snapshot ->
                if (!hasInitializedStream) return@collect
                val currentItem = currentPlayerItem() ?: return@collect
                if (currentItem.isLocal) return@collect

                val urlChanged =
                    !snapshot.currentBaseUrl.isNullOrBlank() &&
                        snapshot.currentBaseUrl != activeBaseUrl
                val targetBitrate =
                    if (userOverrodeBitrate) {
                        selectedBitrate
                    } else {
                        bitrateForTier(snapshot.networkTier)
                    }
                val bitrateChanged =
                    !userOverrodeBitrate &&
                        snapshot.networkTier != activeNetworkTier &&
                        targetBitrate != selectedBitrate

                if (urlChanged || bitrateChanged) {
                    activeBaseUrl = snapshot.currentBaseUrl ?: activeBaseUrl
                    activeNetworkTier = snapshot.networkTier
                    reloadCurrentStream(
                        newMaxBitrate = targetBitrate,
                        newAudioStreamIndex = currentItem.selectedAudioStreamIndex,
                    )
                } else {
                    activeNetworkTier = snapshot.networkTier
                }
            }
        }
    }

    private fun PlayerItem.toMediaItem(): MediaItem {
        val streamUrl = mediaSourceUri
        val mediaSubtitles = externalSubtitles.map { externalSubtitle ->
            val subtitleBuilder =
                MediaItem.SubtitleConfiguration.Builder(externalSubtitle.uri)
                    .setLabel(
                        externalSubtitle.title.ifBlank { application.getString(R.string.external) },
                    )
                    .setMimeType(externalSubtitle.mimeType)
                    .setLanguage(externalSubtitle.language)
            if (externalSubtitle.streamIndex != null) {
                subtitleBuilder.setId("ext_${externalSubtitle.streamIndex}")
            }
            if (
                selectedSubtitleStreamIndex != null &&
                    selectedSubtitleStreamIndex == externalSubtitle.streamIndex
            ) {
                subtitleBuilder.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            }
            subtitleBuilder.build()
        }

        Timber.d("Stream url: $streamUrl")
        val builder =
            MediaItem.Builder()
                .setMediaId(itemId.toString())
                .setUri(streamUrl)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
                .setSubtitleConfigurations(mediaSubtitles)
        if (isTranscoding) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun releasePlayer() {
        val currentItem = currentPlayerItem()
        val mediaId = player.currentMediaItem?.mediaId
        val position = player.currentPosition
        val duration = player.duration
        GlobalScope.launch {
            delay(200L)
            try {
                if (mediaId != null && duration != C.TIME_UNSET) {
                    Timber.d("Sending playback stop")
                    repository.postPlaybackStop(
                        UUID.fromString(mediaId),
                        position.times(10000),
                        position.div(duration.toFloat()).times(100).toInt(),
                        mediaSourceId = currentItem?.mediaSourceId,
                        playSessionId = currentItem?.playSessionId,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e)
            }
        }

        _uiState.update { it.copy(currentTrickplay = null) }
        playWhenReady = false
        playbackPosition = 0L
        currentMediaItemIndex = 0
        player.removeListener(this)
        player.release()
    }

    fun updatePlaybackProgress() {
        Timber.d("Updating playback progress")
        viewModelScope.launch(Dispatchers.Main) {
            savedStateHandle["position"] = player.currentPosition
            if (player.currentMediaItem != null && player.currentMediaItem!!.mediaId.isNotEmpty()) {
                val itemId = UUID.fromString(player.currentMediaItem!!.mediaId)
                val currentItem = currentPlayerItem()
                try {
                    repository.postPlaybackProgress(
                        itemId,
                        player.currentPosition.times(10000),
                        !player.isPlaying,
                        mediaSourceId = currentItem?.mediaSourceId,
                        playSessionId = currentItem?.playSessionId,
                        playMethod =
                            if (currentItem?.isTranscoding == true) {
                                PlayMethod.TRANSCODE
                            } else {
                                PlayMethod.DIRECT_PLAY
                            },
                    )
                } catch (e: Exception) {
                    Timber.e(e)
                }
            }
        }
    }

    fun updateCurrentSegment() {
        Timber.d("Updating current segment")
        viewModelScope.launch(Dispatchers.Main) {
            if (currentMediaItemSegments.isEmpty()) {
                return@launch
            }

            val milliSeconds = player.currentPosition

            // Get current segment, - 100 milliseconds to avoid showing button after segment ends
            val currentSegment = currentMediaItemSegments.find { segment ->
                milliSeconds in segment.startTicks..<(segment.endTicks - 100L)
            }

            if (currentSegment == null) {
                // Remove button if not pressed and there is no current segment
                if (_uiState.value.currentSegment != null) {
                    _uiState.update { it.copy(currentSegment = null) }
                }
                return@launch
            }

            Timber.tag("SegmentInfo").d("currentSegment: %s", currentSegment)

            if (
                segmentsAutoSkip &&
                    segmentsAutoSkipTypes.contains(currentSegment.type.toString()) &&
                    (segmentsAutoSkipMode == Constants.PlayerMediaSegmentsAutoSkip.ALWAYS ||
                        (segmentsAutoSkipMode == Constants.PlayerMediaSegmentsAutoSkip.PIP &&
                            isInPictureInPictureMode))
            ) {
                // Auto Skip segment
                skipSegment(currentSegment)
            } else if (segmentsSkipButtonTypes.contains(currentSegment.type.toString())) {
                // Skip Button segment
                _uiState.update {
                    it.copy(
                        currentSegment = currentSegment,
                        currentSkipButtonStringRes = getSkipButtonTextStringId(currentSegment),
                    )
                }
            } else {
                _uiState.update { it.copy(currentSegment = null) }
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        Timber.d("Playing MediaItem: ${mediaItem?.mediaId}")
        savedStateHandle["mediaItemIndex"] = player.currentMediaItemIndex
        val targetMediaId = mediaItem?.mediaId ?: player.currentMediaItem?.mediaId
        val matchedItem = items.firstOrNull { it.itemId.toString() == targetMediaId }
        if (matchedItem != null) {
            if (matchedItem.itemId != lastTransitionedItemId) {
                val isFirstTransition = lastTransitionedItemId == null
                lastTransitionedItemId = matchedItem.itemId
                appliedInitialAudioForItemId = null
                appliedInitialSubForItemId = null
                pendingExoSubtitleRefresh = false
                val resolvedSub =
                    if (isFirstTransition && currentSelectedSubtitleStreamIndex != null) {
                        currentSelectedSubtitleStreamIndex
                    } else {
                        resolveLatestRememberedSubtitleIndex(matchedItem)
                    }
                val resolvedAudio =
                    if (isFirstTransition && currentSelectedAudioStreamIndex != null) {
                        currentSelectedAudioStreamIndex
                    } else {
                        resolveLatestRememberedAudioIndex(matchedItem)
                    }
                currentSelectedSubtitleStreamIndex = resolvedSub
                currentSelectedAudioStreamIndex = resolvedAudio
                player.trackSelectionParameters =
                    player.trackSelectionParameters
                        .buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .setTrackTypeDisabled(
                            C.TRACK_TYPE_TEXT,
                            resolvedSub == AppPreferences.SUBTITLE_OFF,
                        )
                        .build()
            }
            val savedOffsetMs = appPreferences.getSubtitleOffsetMs(matchedItem.subtitleOffsetKey)
            applySubtitleOffsetInternal(offsetMs = savedOffsetMs, persist = false)
            if (savedOffsetMs != 0L && lastRestoredOffsetItemId != matchedItem.itemId) {
                eventsChannel.trySend(PlayerEvents.SubtitleOffsetRestored(savedOffsetMs))
            }
            lastRestoredOffsetItemId = matchedItem.itemId
        }
        viewModelScope.launch {
            try {
                items
                    .first { it.itemId.toString() == targetMediaId }
                    .let { item ->
                        val itemTitle =
                            if (item.parentIndexNumber != null && item.indexNumber != null) {
                                if (item.indexNumberEnd == null) {
                                    "S${item.parentIndexNumber}:E${item.indexNumber} - ${item.name}"
                                } else {
                                    "S${item.parentIndexNumber}:E${item.indexNumber}-${item.indexNumberEnd} - ${item.name}"
                                }
                            } else {
                                item.name
                            }
                        _uiState.update {
                            it.copy(
                                currentItemTitle = itemTitle,
                                currentSegment = null,
                                currentChapters = item.chapters,
                                fileLoaded = false,
                                selectedBitrate = selectedBitrate,
                                sourceBitrate = item.sourceBitrate,
                                isTranscoding = item.isTranscoding,
                                isLocal = item.isLocal,
                            )
                        }

                        val targetSub = item.selectedSubtitleStreamIndex
                        if (
                            item.isTranscoding &&
                                targetSub != null &&
                                targetSub != AppPreferences.SUBTITLE_OFF &&
                                item.externalSubtitles.none { it.streamIndex == targetSub } &&
                                droppedSubtitleNotifiedForItemId != item.itemId
                        ) {
                            droppedSubtitleNotifiedForItemId = item.itemId
                            eventsChannel.trySend(
                                PlayerEvents.ShowMessage(
                                    R.string.subtitle_dropped_during_transcode,
                                ),
                            )
                        }

                        repository.postPlaybackStart(
                            item.itemId,
                            mediaSourceId = item.mediaSourceId,
                            playSessionId = item.playSessionId,
                            playMethod =
                                if (item.isTranscoding) {
                                    PlayMethod.TRANSCODE
                                } else {
                                    PlayMethod.DIRECT_PLAY
                                },
                        )

                        if (segmentsSkipButton || segmentsAutoSkip) {
                            getSegments(item.itemId)
                        }

                        if (appPreferences.getValue(appPreferences.playerTrickplay)) {
                            getTrickplay(item)
                        }

                        playlistManager.setCurrentMediaItemIndex(item.itemId)

                        val previousItem = playlistManager.getPreviousPlayerItem()
                        if (previousItem != null) {
                            items.add(player.currentMediaItemIndex, previousItem)
                            player.addMediaItem(
                                player.currentMediaItemIndex,
                                previousItem.toMediaItem(),
                            )
                        }

                        val nextItem = playlistManager.getNextPlayerItem()
                        if (nextItem != null) {
                            items.add(player.currentMediaItemIndex + 1, nextItem)
                            player.addMediaItem(
                                player.currentMediaItemIndex + 1,
                                nextItem.toMediaItem(),
                            )
                        }

                        Timber.tag("PlayerItems").d(items.map { it.indexNumber }.toString())
                    }
            } catch (e: Exception) {
                Timber.e(e)
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // Report playback stopped for current item and transition to the next one
        if (
            !playWhenReady &&
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                player.playbackState == ExoPlayer.STATE_READY
        ) {
            viewModelScope.launch {
                val currentItem = currentPlayerItem()
                val mediaId = player.currentMediaItem?.mediaId
                val position = player.currentPosition
                val duration = player.duration
                try {
                    repository.postPlaybackStop(
                        UUID.fromString(mediaId),
                        position.times(10000),
                        position.div(duration.toFloat()).times(100).toInt(),
                        mediaSourceId = currentItem?.mediaSourceId,
                        playSessionId = currentItem?.playSessionId,
                    )
                } catch (e: Exception) {
                    Timber.e(e)
                }
                player.seekToNextMediaItem()
                player.play()
            }
        }
    }

    override fun onPlaybackStateChanged(state: Int) {
        var stateString = "UNKNOWN_STATE             -"
        when (state) {
            ExoPlayer.STATE_IDLE -> {
                stateString = "ExoPlayer.STATE_IDLE      -"
            }
            ExoPlayer.STATE_BUFFERING -> {
                stateString = "ExoPlayer.STATE_BUFFERING -"
            }
            ExoPlayer.STATE_READY -> {
                stateString = "ExoPlayer.STATE_READY     -"
                if (playbackSpeed != 1f) {
                    player.setPlaybackSpeed(playbackSpeed)
                }
                if (pendingExoSubtitleRefresh) {
                    pendingExoSubtitleRefresh = false
                    val pos = player.currentPosition
                    if (pos != C.TIME_UNSET && pos >= 0L) {
                        player.seekTo(pos)
                    }
                }
                _uiState.update { it.copy(fileLoaded = true) }
            }
            ExoPlayer.STATE_ENDED -> {
                stateString = "ExoPlayer.STATE_ENDED     -"
                eventsChannel.trySend(PlayerEvents.NavigateBack)
            }
        }
        Timber.d("Changed player state to $stateString")
    }

    override fun onCleared() {
        super.onCleared()
        Timber.d("Clearing Player ViewModel")
        releasePlayer()
    }

    override fun onTracksChanged(tracks: Tracks) {
        val currentItem = currentPlayerItem() ?: return
        if (tracks.groups.isEmpty()) return

        var paramsBuilder = player.trackSelectionParameters.buildUpon()
        var paramsChanged = false
        var shouldRefreshExoSubtitle = false

        if (appliedInitialAudioForItemId != currentItem.itemId) {
            val audioGroups =
                tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
            val targetAudio =
                currentSelectedAudioStreamIndex ?: currentItem.selectedAudioStreamIndex
            if (!currentItem.isTranscoding && targetAudio != null && audioGroups.isNotEmpty()) {
                val ordinal = currentItem.embeddedAudioStreamIndices.indexOf(targetAudio)
                val targetGroup = audioGroups.getOrNull(ordinal)
                if (targetGroup != null) {
                    if (!targetGroup.isSelected) {
                        paramsBuilder =
                            paramsBuilder
                                .setOverrideForType(
                                    TrackSelectionOverride(targetGroup.mediaTrackGroup, 0),
                                )
                                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        paramsChanged = true
                    }
                    appliedInitialAudioForItemId = currentItem.itemId
                }
            } else if (audioGroups.isNotEmpty() || currentItem.isTranscoding) {
                appliedInitialAudioForItemId = currentItem.itemId
            }
        }

        if (appliedInitialSubForItemId != currentItem.itemId) {
            val targetSub =
                currentSelectedSubtitleStreamIndex ?: currentItem.selectedSubtitleStreamIndex
            val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
            if (targetSub == null) {
                appliedInitialSubForItemId = currentItem.itemId
            } else if (targetSub == AppPreferences.SUBTITLE_OFF) {
                if (
                    !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                ) {
                    paramsBuilder =
                        paramsBuilder
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    paramsChanged = true
                }
                appliedInitialSubForItemId = currentItem.itemId
            } else {
                val targetGroup = findTextTrackGroup(currentItem, textGroups, targetSub)
                if (targetGroup != null) {
                    if (!targetGroup.isSelected) {
                        paramsBuilder =
                            paramsBuilder
                                .setOverrideForType(
                                    TrackSelectionOverride(targetGroup.mediaTrackGroup, 0),
                                )
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        paramsChanged = true
                        if (
                            player !is MPVPlayer &&
                                (currentItem.isTranscoding ||
                                    targetGroup.mediaTrackGroup
                                        .getFormat(0)
                                        .id
                                        ?.startsWith("ext_") == true)
                        ) {
                            shouldRefreshExoSubtitle = true
                        }
                    }
                    appliedInitialSubForItemId = currentItem.itemId
                } else {
                    val existsInItem =
                        currentItem.externalSubtitles.any { it.streamIndex == targetSub } ||
                            (!currentItem.isTranscoding &&
                                currentItem.embeddedSubtitleStreamIndices.contains(targetSub))
                    if (!existsInItem) {
                        appliedInitialSubForItemId = currentItem.itemId
                    }
                }
            }
        }

        if (paramsChanged) {
            player.trackSelectionParameters = paramsBuilder.build()
            if (shouldRefreshExoSubtitle) {
                val pos = player.currentPosition
                if (
                    pos != C.TIME_UNSET && pos >= 0L && player.playbackState == Player.STATE_READY
                ) {
                    player.seekTo(pos)
                } else {
                    pendingExoSubtitleRefresh = true
                }
            }
        }
    }

    private fun extractExternalSubtitleStreamIndex(group: Tracks.Group): Int? {
        val formatId = group.mediaTrackGroup.getFormat(0).id
        if (formatId != null) {
            EXTERNAL_SUB_ID_REGEX.find(formatId)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                return it
            }
        }
        val groupId = group.mediaTrackGroup.id
        EXTERNAL_SUB_ID_REGEX.find(groupId)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        return null
    }

    private fun isCeaSubtitleGroup(group: Tracks.Group): Boolean {
        val mime = group.mediaTrackGroup.getFormat(0).sampleMimeType
        return mime == MimeTypes.APPLICATION_CEA608 || mime == MimeTypes.APPLICATION_CEA708
    }

    private fun findTextTrackGroup(
        item: PlayerItem,
        textGroups: List<Tracks.Group>,
        streamIndex: Int,
    ): Tracks.Group? {
        textGroups
            .firstOrNull { extractExternalSubtitleStreamIndex(it) == streamIndex }
            ?.let {
                return it
            }

        val extIndex = item.externalSubtitles.indexOfFirst { it.streamIndex == streamIndex }
        if (extIndex >= 0) {
            val extSub = item.externalSubtitles[extIndex]
            val expectedLabel =
                extSub.title.ifBlank { application.getString(R.string.external) }
            textGroups
                .firstOrNull { group ->
                    val fmt = group.mediaTrackGroup.getFormat(0)
                    (fmt.label == extSub.title || fmt.label == expectedLabel) &&
                        (extSub.language.isBlank() ||
                            fmt.language.equals(extSub.language, ignoreCase = true))
                }
                ?.let {
                    return it
                }
            if (player is MPVPlayer) {
                val expectedPos =
                    (if (item.isTranscoding) 0 else item.embeddedSubtitleStreamIndices.size) +
                        extIndex
                textGroups.getOrNull(expectedPos)?.let {
                    return it
                }
            } else {
                val nonCeaGroups = textGroups.filter { !isCeaSubtitleGroup(it) }
                val expectedPos =
                    if (item.isTranscoding) {
                        extIndex
                    } else {
                        item.embeddedSubtitleStreamIndices.size + extIndex
                    }
                nonCeaGroups.getOrNull(expectedPos)?.let {
                    return it
                }
            }
        }

        if (!item.isTranscoding) {
            val embeddedOrdinal = item.embeddedSubtitleStreamIndices.indexOf(streamIndex)
            if (embeddedOrdinal >= 0) {
                val embeddedGroups =
                    textGroups.filter {
                        extractExternalSubtitleStreamIndex(it) == null && !isCeaSubtitleGroup(it)
                    }
                return embeddedGroups.getOrNull(embeddedOrdinal)
            }
        }
        return null
    }

    fun switchToTrack(trackType: @C.TrackType Int, index: Int) {
        val currentItem = currentPlayerItem()
        val supportedGroups =
            player.currentTracks.groups.filter { it.type == trackType && it.isSupported }

        // Index -1 equals disable track
        if (index == -1) {
            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .clearOverridesOfType(trackType)
                    .setTrackTypeDisabled(trackType, true)
                    .build()
            if (trackType == C.TRACK_TYPE_TEXT) {
                currentSelectedSubtitleStreamIndex = AppPreferences.SUBTITLE_OFF
                if (currentItem != null) {
                    persistTrackSelection(currentItem, trackType, AppPreferences.SUBTITLE_OFF)
                }
            }
        } else {
            val selectedGroup = supportedGroups.getOrNull(index) ?: return
            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .setOverrideForType(TrackSelectionOverride(selectedGroup.mediaTrackGroup, 0))
                    .setTrackTypeDisabled(trackType, false)
                    .build()

            if (trackType == C.TRACK_TYPE_TEXT) {
                val resolvedIndex =
                    if (currentItem != null) {
                        resolveStreamIndexForGroup(currentItem, trackType, supportedGroups, index)
                    } else {
                        null
                    }
                val fmt = selectedGroup.mediaTrackGroup.getFormat(0)
                Timber.d(
                    "Resolved subtitle streamIndex=%s for index=%d formatId=%s groupId=%s label=%s",
                    resolvedIndex,
                    index,
                    fmt.id,
                    selectedGroup.mediaTrackGroup.id,
                    fmt.label,
                )
                currentSelectedSubtitleStreamIndex = resolvedIndex
                if (currentItem != null && resolvedIndex != null) {
                    persistTrackSelection(currentItem, trackType, resolvedIndex)
                }

                // Force ExoPlayer to pull lazy-loaded external subtitles and refresh cues
                // immediately
                val isExternalOrTranscode =
                    currentItem?.isTranscoding == true ||
                        extractExternalSubtitleStreamIndex(selectedGroup) != null
                if (player !is MPVPlayer && isExternalOrTranscode) {
                    val pos = player.currentPosition
                    if (pos != C.TIME_UNSET && pos >= 0L) {
                        player.seekTo(pos)
                    }
                }
            } else if (trackType == C.TRACK_TYPE_AUDIO && currentItem != null) {
                val resolvedIndex =
                    resolveStreamIndexForGroup(currentItem, trackType, supportedGroups, index)
                currentSelectedAudioStreamIndex = resolvedIndex
                if (resolvedIndex != null) {
                    persistTrackSelection(currentItem, trackType, resolvedIndex)
                }
            }
        }
    }

    private fun resolveLatestRememberedSubtitleIndex(item: PlayerItem): Int? {
        val itemScopeKey =
            if (item.seasonId != null) {
                TrackSelectionHelper.episodeScopeKey(item.itemId)
            } else {
                TrackSelectionHelper.movieScopeKey(item.itemId)
            }
        val seasonScopeKey = item.seasonId?.let { TrackSelectionHelper.seasonScopeKey(it) }

        val rememberedItemIndex = appPreferences.getRememberedSubtitleStreamIndex(itemScopeKey)
        if (rememberedItemIndex != null) {
            if (rememberedItemIndex == AppPreferences.SUBTITLE_OFF) {
                return AppPreferences.SUBTITLE_OFF
            }
            if (item.subtitleTrackSignatures.containsKey(rememberedItemIndex)) {
                return rememberedItemIndex
            }
        }

        if (seasonScopeKey != null) {
            val seasonSig = appPreferences.getRememberedSubtitleSignature(seasonScopeKey)
            if (seasonSig == AppPreferences.TRACK_SIGNATURE_OFF) {
                return AppPreferences.SUBTITLE_OFF
            }
            if (seasonSig != null) {
                matchStreamIndexBySignature(item.subtitleTrackSignatures, seasonSig)?.let {
                    return it
                }
            }
        }

        return item.selectedSubtitleStreamIndex
    }

    private fun resolveLatestRememberedAudioIndex(item: PlayerItem): Int? {
        val itemScopeKey =
            if (item.seasonId != null) {
                TrackSelectionHelper.episodeScopeKey(item.itemId)
            } else {
                TrackSelectionHelper.movieScopeKey(item.itemId)
            }
        val seasonScopeKey = item.seasonId?.let { TrackSelectionHelper.seasonScopeKey(it) }

        val rememberedItemIndex = appPreferences.getRememberedAudioStreamIndex(itemScopeKey)
        if (
            rememberedItemIndex != null &&
                item.audioTrackSignatures.containsKey(rememberedItemIndex)
        ) {
            return rememberedItemIndex
        }

        if (seasonScopeKey != null) {
            val seasonSig = appPreferences.getRememberedAudioSignature(seasonScopeKey)
            if (seasonSig != null) {
                matchStreamIndexBySignature(item.audioTrackSignatures, seasonSig)?.let {
                    return it
                }
            }
        }

        return item.selectedAudioStreamIndex
    }

    private fun matchStreamIndexBySignature(
        signatures: Map<Int, String>,
        targetSignature: String,
    ): Int? {
        if (signatures.isEmpty()) return null
        signatures.entries.firstOrNull { it.value == targetSignature }?.key?.let {
            return it
        }

        val parts = targetSignature.split('\u001F')
        if (parts.size < 5) return null
        val targetLang = parts[1]
        val targetCodec = parts[2]
        val targetIsExternal = parts[3]
        val targetTitle = parts[4]

        signatures.entries
            .firstOrNull { (_, sig) ->
                val p = sig.split('\u001F')
                p.size >= 5 &&
                    p[1] == targetLang &&
                    p[2] == targetCodec &&
                    p[3] == targetIsExternal &&
                    p[4] == targetTitle
            }
            ?.key
            ?.let {
                return it
            }

        if (targetLang.isNotBlank()) {
            signatures.entries
                .firstOrNull { (_, sig) ->
                    val p = sig.split('\u001F')
                    p.size >= 5 && p[1] == targetLang && p[3] == targetIsExternal
                }
                ?.key
                ?.let {
                    return it
                }
        }

        return null
    }

    private fun resolveStreamIndexForGroup(
        item: PlayerItem,
        trackType: @C.TrackType Int,
        supportedGroups: List<Tracks.Group>,
        index: Int,
    ): Int? {
        if (trackType == C.TRACK_TYPE_AUDIO) {
            return item.embeddedAudioStreamIndices.getOrNull(index)
        }
        if (trackType != C.TRACK_TYPE_TEXT) return null

        val group = supportedGroups.getOrNull(index) ?: return null
        extractExternalSubtitleStreamIndex(group)?.let {
            return it
        }

        val format = group.mediaTrackGroup.getFormat(0)
        if (player is MPVPlayer) {
            val embeddedCount =
                if (item.isTranscoding) 0 else item.embeddedSubtitleStreamIndices.size
            if (!item.isTranscoding && index < embeddedCount) {
                return item.embeddedSubtitleStreamIndices.getOrNull(index)
            }
            val externalOffset = index - embeddedCount
            item.externalSubtitles.getOrNull(externalOffset)?.streamIndex?.let {
                return it
            }
            item.externalSubtitles
                .firstOrNull { ext ->
                    ext.streamIndex != null &&
                        ext.title == format.label &&
                        (ext.language.isBlank() || ext.language == format.language)
                }
                ?.streamIndex
                ?.let {
                    return it
                }
            return null
        }

        if (item.isTranscoding) {
            item.externalSubtitles
                .firstOrNull { ext ->
                    val expectedLabel =
                        ext.title.ifBlank { application.getString(R.string.external) }
                    ext.streamIndex != null &&
                        (format.label == ext.title || format.label == expectedLabel) &&
                        (ext.language.isBlank() ||
                            format.language.equals(ext.language, ignoreCase = true))
                }
                ?.streamIndex
                ?.let {
                    return it
                }
            val nonCeaGroups = supportedGroups.filter { !isCeaSubtitleGroup(it) }
            val pos = nonCeaGroups.indexOf(group)
            return item.externalSubtitles.getOrNull(pos)?.streamIndex
        }

        val embeddedGroups =
            supportedGroups.filter {
                extractExternalSubtitleStreamIndex(it) == null && !isCeaSubtitleGroup(it)
            }
        val embeddedIndex = embeddedGroups.indexOf(group)
        if (embeddedIndex in item.embeddedSubtitleStreamIndices.indices) {
            return item.embeddedSubtitleStreamIndices[embeddedIndex]
        }

        item.externalSubtitles
            .firstOrNull { ext ->
                val expectedLabel = ext.title.ifBlank { application.getString(R.string.external) }
                ext.streamIndex != null &&
                    (format.label == ext.title || format.label == expectedLabel) &&
                    (ext.language.isBlank() ||
                        format.language.equals(ext.language, ignoreCase = true))
            }
            ?.streamIndex
            ?.let {
                return it
            }

        val extOffset = embeddedIndex - item.embeddedSubtitleStreamIndices.size
        return if (extOffset >= 0) {
            item.externalSubtitles.getOrNull(extOffset)?.streamIndex
        } else {
            null
        }
    }

    private fun persistTrackSelection(
        item: PlayerItem,
        trackType: @C.TrackType Int,
        streamIndex: Int,
    ) {
        val itemScopeKey =
            if (item.seasonId != null) {
                TrackSelectionHelper.episodeScopeKey(item.itemId)
            } else {
                TrackSelectionHelper.movieScopeKey(item.itemId)
            }
        val seasonScopeKey = item.seasonId?.let { TrackSelectionHelper.seasonScopeKey(it) }

        when (trackType) {
            C.TRACK_TYPE_AUDIO -> {
                appPreferences.setRememberedAudioStreamIndex(itemScopeKey, streamIndex)
                if (seasonScopeKey != null) {
                    item.audioTrackSignatures[streamIndex]?.let { sig ->
                        appPreferences.setRememberedAudioSignature(seasonScopeKey, sig)
                    }
                }
            }
            C.TRACK_TYPE_TEXT -> {
                appPreferences.setRememberedSubtitleStreamIndex(itemScopeKey, streamIndex)
                if (seasonScopeKey != null) {
                    val sig =
                        if (streamIndex == AppPreferences.SUBTITLE_OFF) {
                            AppPreferences.TRACK_SIGNATURE_OFF
                        } else {
                            item.subtitleTrackSignatures[streamIndex]
                        }
                    if (sig != null) {
                        appPreferences.setRememberedSubtitleSignature(seasonScopeKey, sig)
                    }
                }
            }
        }
    }

    fun previewSubtitleOffsetMs(offsetMs: Long) {
        applySubtitleOffsetInternal(offsetMs = offsetMs, persist = false)
    }

    fun commitSubtitleOffsetMs(offsetMs: Long) {
        applySubtitleOffsetInternal(offsetMs = offsetMs, persist = true)
    }

    fun adjustSubtitleOffsetMs(deltaMs: Long) {
        commitSubtitleOffsetMs(_uiState.value.subtitleOffsetMs + deltaMs)
    }

    fun resetSubtitleOffset() {
        commitSubtitleOffsetMs(0L)
    }

    private fun applySubtitleOffsetInternal(offsetMs: Long, persist: Boolean) {
        val clamped = offsetMs.coerceIn(MIN_SUBTITLE_OFFSET_MS, MAX_SUBTITLE_OFFSET_MS)
        subtitleOffsetUs.set(clamped * 1000L)
        val currentPlayer = player
        if (currentPlayer is MPVPlayer) {
            currentPlayer.setSubtitleDelayMs(clamped)
        } else if (currentPlayer is ExoPlayer) {
            subtitleOffsetRenderer?.let { renderer ->
                runCatching {
                    currentPlayer
                        .createMessage(renderer)
                        .setType(SubtitleOffsetTextRenderer.MSG_REFRESH_SUBTITLE_OFFSET)
                        .send()
                }
            }
        }
        _uiState.update { it.copy(subtitleOffsetMs = clamped) }
        if (persist) {
            currentPlayerItem()?.let { item ->
                appPreferences.setSubtitleOffsetMs(item.subtitleOffsetKey, clamped)
            }
        }
    }

    fun selectSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
        playbackSpeed = speed
    }

    fun isCurrentItemTranscoding(): Boolean = currentPlayerItem()?.isTranscoding == true

    fun getCurrentAudioStreams(): List<PlayerAudioStream> =
        currentPlayerItem()?.audioStreams.orEmpty()

    fun getSelectedAudioStreamIndex(): Int? = currentPlayerItem()?.selectedAudioStreamIndex

    fun selectBitrate(maxBitrate: Int) {
        if (maxBitrate == selectedBitrate) return
        userOverrodeBitrate = true
        reloadCurrentStream(
            newMaxBitrate = maxBitrate,
            newAudioStreamIndex = currentPlayerItem()?.selectedAudioStreamIndex,
        )
    }

    fun selectTranscodeAudioStream(audioStreamIndex: Int) {
        currentPlayerItem()?.let { item ->
            persistTrackSelection(item, C.TRACK_TYPE_AUDIO, audioStreamIndex)
        }
        reloadCurrentStream(newMaxBitrate = selectedBitrate, newAudioStreamIndex = audioStreamIndex)
    }

    private fun reloadCurrentStream(newMaxBitrate: Int, newAudioStreamIndex: Int?) {
        val currentItem = currentPlayerItem() ?: return
        if (currentItem.isLocal) return

        val savedPosition = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration
        val wasPlaying = player.playWhenReady
        val savedSpeed = playbackSpeed

        selectedBitrate = newMaxBitrate
        playlistManager.maxBitrate = newMaxBitrate
        _uiState.update { it.copy(selectedBitrate = newMaxBitrate, fileLoaded = false) }

        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            if (currentItem.isTranscoding && currentItem.playSessionId != null) {
                try {
                    val percentage =
                        if (duration > 0L && duration != C.TIME_UNSET) {
                            (savedPosition.toFloat() / duration * 100).toInt()
                        } else {
                            0
                        }
                    repository.postPlaybackStop(
                        currentItem.itemId,
                        savedPosition.times(10000),
                        percentage,
                        mediaSourceId = currentItem.mediaSourceId,
                        playSessionId = currentItem.playSessionId,
                    )
                } catch (e: Exception) {
                    Timber.e(e)
                }
            }

            val preservedSubtitleIndex =
                when {
                    currentSelectedSubtitleStreamIndex != null -> currentSelectedSubtitleStreamIndex
                    player.trackSelectionParameters.disabledTrackTypes.contains(
                        C.TRACK_TYPE_TEXT,
                    ) -> AppPreferences.SUBTITLE_OFF
                    else -> {
                        val activeTextGroups =
                            player.currentTracks.groups.filter {
                                it.type == C.TRACK_TYPE_TEXT && it.isSupported
                            }
                        val activeIdx = activeTextGroups.indexOfFirst { it.isSelected }
                        if (activeIdx >= 0) {
                            resolveStreamIndexForGroup(
                                currentItem,
                                C.TRACK_TYPE_TEXT,
                                activeTextGroups,
                                activeIdx,
                            ) ?: currentItem.selectedSubtitleStreamIndex
                        } else {
                            currentItem.selectedSubtitleStreamIndex
                        }
                    }
                }
            val reloadedItem =
                try {
                    playlistManager.reloadCurrentItem(
                        itemId = currentItem.itemId,
                        mediaSourceId = currentItem.mediaSourceId,
                        playbackPosition = savedPosition,
                        audioStreamIndex = newAudioStreamIndex,
                        subtitleStreamIndex = preservedSubtitleIndex,
                    )
                } catch (e: Exception) {
                    Timber.e(e)
                    Toast.makeText(application, e.localizedMessage, Toast.LENGTH_LONG).show()
                    null
                } ?: return@launch

            items = mutableListOf(reloadedItem)
            currentMediaItemIndex = 0

            _uiState.update {
                it.copy(
                    sourceBitrate = reloadedItem.sourceBitrate,
                    isTranscoding = reloadedItem.isTranscoding,
                    isLocal = reloadedItem.isLocal,
                )
            }

            appliedInitialAudioForItemId = null
            appliedInitialSubForItemId = null
            pendingExoSubtitleRefresh = false
            currentSelectedAudioStreamIndex = reloadedItem.selectedAudioStreamIndex
            currentSelectedSubtitleStreamIndex = reloadedItem.selectedSubtitleStreamIndex
            lastTransitionedItemId = null

            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    .setTrackTypeDisabled(
                        C.TRACK_TYPE_TEXT,
                        reloadedItem.selectedSubtitleStreamIndex == AppPreferences.SUBTITLE_OFF,
                    )
                    .build()

            player.setMediaItems(mutableListOf(reloadedItem.toMediaItem()), 0, savedPosition)
            player.prepare()
            player.setPlaybackSpeed(savedSpeed)
            player.playWhenReady = wasPlaying
        }
    }

    private suspend fun getSegments(itemId: UUID) {
        try {
            currentMediaItemSegments = repository.getSegments(itemId)
        } catch (e: Exception) {
            currentMediaItemSegments = emptyList()
            Timber.e(e)
        }
    }

    private suspend fun getTrickplay(item: PlayerItem) {
        val trickplayInfo = item.trickplayInfo ?: return
        Timber.d("Trickplay Resolution: ${trickplayInfo.width}")

        withContext(Dispatchers.Default) {
            val maxIndex =
                ceil(
                        trickplayInfo.thumbnailCount
                            .toDouble()
                            .div(trickplayInfo.tileWidth * trickplayInfo.tileHeight),
                    )
                    .toInt()
            val bitmaps = mutableListOf<Bitmap>()

            for (i in 0..maxIndex) {
                repository.getTrickplayData(item.itemId, trickplayInfo.width, i)?.let { byteArray ->
                    val fullBitmap = BitmapFactory.decodeByteArray(byteArray, 0, byteArray.size)
                    for (offsetY in
                        0..<trickplayInfo.height * trickplayInfo.tileHeight step
                            trickplayInfo.height) {
                        for (offsetX in
                            0..<trickplayInfo.width * trickplayInfo.tileWidth step
                                trickplayInfo.width) {
                            val bitmap =
                                Bitmap.createBitmap(
                                    fullBitmap,
                                    offsetX,
                                    offsetY,
                                    trickplayInfo.width,
                                    trickplayInfo.height,
                                )
                            bitmaps.add(bitmap)
                        }
                    }
                }
            }
            _uiState.update {
                it.copy(currentTrickplay = Trickplay(trickplayInfo.interval, bitmaps))
            }
        }
    }

    fun skipSegment(segment: FindroidSegment) {
        if (shouldSkipToNextEpisode(segment)) {
            player.seekToNextMediaItem()
        } else {
            player.seekTo(segment.endTicks)
        }
        _uiState.update { it.copy(currentSegment = null) }
    }

    // Check if the outro segment's end time is within n milliseconds of the player's total duration
    private fun shouldSkipToNextEpisode(segment: FindroidSegment): Boolean {
        return if (segment.type == FindroidSegmentType.OUTRO && player.hasNextMediaItem()) {
            val segmentEndTimeMillis = segment.endTicks
            val playerDurationMillis = player.duration
            val thresholdMillis =
                playerDurationMillis -
                    appPreferences.getValue(appPreferences.playerMediaSegmentsNextEpisodeThreshold)

            segmentEndTimeMillis > thresholdMillis
        } else {
            false
        }
    }

    private fun getSkipButtonTextStringId(segment: FindroidSegment): Int {
        return when (shouldSkipToNextEpisode(segment)) {
            true -> R.string.player_controls_next_episode
            false ->
                when (segment.type) {
                    FindroidSegmentType.INTRO -> R.string.player_controls_skip_intro
                    FindroidSegmentType.OUTRO -> R.string.player_controls_skip_outro
                    FindroidSegmentType.RECAP -> R.string.player_controls_skip_recap
                    FindroidSegmentType.COMMERCIAL -> R.string.player_controls_skip_commercial
                    FindroidSegmentType.PREVIEW -> R.string.player_controls_skip_preview
                    else -> R.string.player_controls_skip_unknown
                }
        }
    }

    /**
     * Get chapters of current item
     *
     * @return list of [PlayerChapter]
     */
    private fun getChapters(): List<PlayerChapter> {
        return uiState.value.currentChapters
    }

    /**
     * Get the index of the current chapter
     *
     * @return the index of the current chapter
     */
    private fun getCurrentChapterIndex(): Int? {
        val chapters = getChapters()

        for (i in chapters.indices.reversed()) {
            if (chapters[i].startPosition < player.currentPosition) {
                return i
            }
        }

        return null
    }

    /**
     * Get the index of the next chapter
     *
     * @return the index of the next chapter
     */
    private fun getNextChapterIndex(): Int? {
        val chapters = getChapters()
        val currentChapterIndex = getCurrentChapterIndex() ?: return null

        return minOf(chapters.size - 1, currentChapterIndex + 1)
    }

    /**
     * Get the index of the previous chapter. Only use this for seeking as it will return the
     * current chapter when player position is more than 5 seconds past the start of the chapter
     *
     * @return the index of the previous chapter
     */
    private fun getPreviousChapterIndex(): Int? {
        val chapters = getChapters()
        val currentChapterIndex = getCurrentChapterIndex() ?: return null

        // Return current chapter when more than 5 seconds past chapter start
        if (player.currentPosition > chapters[currentChapterIndex].startPosition + 5000L) {
            return currentChapterIndex
        }

        return maxOf(0, currentChapterIndex - 1)
    }

    fun isLastChapter(): Boolean =
        getChapters().let { chapters -> getCurrentChapterIndex() == chapters.size - 1 }

    /**
     * Seek to chapter
     *
     * @param [chapterIndex] the index of the chapter to seek to
     * @return the [PlayerChapter] which has been sought to
     */
    private fun seekToChapter(chapterIndex: Int): PlayerChapter? {
        return getChapters().getOrNull(chapterIndex)?.also { chapter ->
            player.seekTo(chapter.startPosition)
        }
    }

    /**
     * Seek to the next chapter
     *
     * @return the [PlayerChapter] which has been sought to
     */
    fun seekToNextChapter(): PlayerChapter? {
        return getNextChapterIndex()?.let { seekToChapter(it) }
    }

    /**
     * Seek to the previous chapter Will seek to start of current chapter if player position is more
     * than 5 seconds past start of chapter
     *
     * @return the [PlayerChapter] which has been sought to
     */
    fun seekToPreviousChapter(): PlayerChapter? {
        return getPreviousChapterIndex()?.let { seekToChapter(it) }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        super.onIsPlayingChanged(isPlaying)
        eventsChannel.trySend(PlayerEvents.IsPlayingChanged(isPlaying))
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        Timber.e(error, "Player error occurred")
        val currentItem = currentPlayerItem()
        if (currentItem != null && !currentItem.isLocal) {
            viewModelScope.launch { connectionManager.evaluateAndApply(force = false) }
        }
    }

    companion object {
        const val MIN_SUBTITLE_OFFSET_MS = -60_000L
        const val MAX_SUBTITLE_OFFSET_MS = 60_000L
        const val SUBTITLE_OFFSET_STEP_MS = 100L
        private val EXTERNAL_SUB_ID_REGEX = Regex("""(?:^|:)ext_(\d+)$""")
    }
}

sealed interface PlayerEvents {
    data object NavigateBack : PlayerEvents

    data class IsPlayingChanged(val isPlaying: Boolean) : PlayerEvents

    data class SubtitleOffsetRestored(val offsetMs: Long) : PlayerEvents

    data class ShowMessage(val messageResId: Int) : PlayerEvents
}
