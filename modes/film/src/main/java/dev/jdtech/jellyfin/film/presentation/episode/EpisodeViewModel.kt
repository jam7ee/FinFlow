package dev.jdtech.jellyfin.film.presentation.episode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.film.domain.VideoMetadataParser
import dev.jdtech.jellyfin.models.FindroidEpisode
import dev.jdtech.jellyfin.models.FindroidItemPerson
import dev.jdtech.jellyfin.models.TrackSelectionHelper
import dev.jdtech.jellyfin.repository.JellyfinRepository
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.PersonKind

@HiltViewModel
class EpisodeViewModel
@Inject
constructor(
    private val repository: JellyfinRepository,
    private val appPreferences: AppPreferences,
    private val videoMetadataParser: VideoMetadataParser,
) : ViewModel() {
    private val _state = MutableStateFlow(EpisodeState())
    val state = _state.asStateFlow()

    lateinit var episodeId: UUID

    fun loadEpisode(episodeId: UUID) {
        this.episodeId = episodeId
        viewModelScope.launch {
            try {
                val episode = repository.getEpisode(episodeId)
                val primarySource = TrackSelectionHelper.primarySource(episode.sources)
                val videoMetadata = primarySource?.let { videoMetadataParser.parse(it) }
                val actors = getActors(episode)
                val displayExtraInfo = appPreferences.getValue(appPreferences.displayExtraInfo)
                val audioStreams = TrackSelectionHelper.audioStreams(primarySource)
                val subtitleStreams = TrackSelectionHelper.subtitleStreams(primarySource)
                val itemScopeKey = TrackSelectionHelper.episodeScopeKey(episodeId)
                val seasonScopeKey = TrackSelectionHelper.seasonScopeKey(episode.seasonId)
                val selectedAudio =
                    TrackSelectionHelper.resolveInitialAudioIndex(
                        source = primarySource,
                        streams = audioStreams,
                        itemScopeKey = itemScopeKey,
                        seasonScopeKey = seasonScopeKey,
                        appPreferences = appPreferences,
                    )
                val selectedSubtitle =
                    TrackSelectionHelper.resolveInitialSubtitleIndex(
                        source = primarySource,
                        streams = subtitleStreams,
                        itemScopeKey = itemScopeKey,
                        seasonScopeKey = seasonScopeKey,
                        appPreferences = appPreferences,
                    )
                _state.emit(
                    _state.value.copy(
                        episode = episode,
                        videoMetadata = videoMetadata,
                        actors = actors,
                        displayExtraInfo = displayExtraInfo,
                        audioStreams = audioStreams,
                        subtitleStreams = subtitleStreams,
                        selectedAudioStreamIndex = selectedAudio,
                        selectedSubtitleStreamIndex = selectedSubtitle,
                    ),
                )
            } catch (e: Exception) {
                _state.emit(_state.value.copy(error = e))
            }
        }
    }

    private suspend fun getActors(item: FindroidEpisode): List<FindroidItemPerson> {
        return withContext(Dispatchers.Default) {
            item.people
                .filter { it.type == PersonKind.ACTOR }
                // Jellyfin 12+ returns a person once per role, keep one card per role
                .distinctBy { it.id to it.role }
        }
    }

    fun refreshTrackSelections() {
        val episode = _state.value.episode ?: return
        val primarySource = TrackSelectionHelper.primarySource(episode.sources)
        val itemScopeKey = TrackSelectionHelper.episodeScopeKey(episode.id)
        val seasonScopeKey = TrackSelectionHelper.seasonScopeKey(episode.seasonId)
        val selectedAudio =
            TrackSelectionHelper.resolveInitialAudioIndex(
                source = primarySource,
                streams = _state.value.audioStreams,
                itemScopeKey = itemScopeKey,
                seasonScopeKey = seasonScopeKey,
                appPreferences = appPreferences,
            )
        val selectedSubtitle =
            TrackSelectionHelper.resolveInitialSubtitleIndex(
                source = primarySource,
                streams = _state.value.subtitleStreams,
                itemScopeKey = itemScopeKey,
                seasonScopeKey = seasonScopeKey,
                appPreferences = appPreferences,
            )
        _state.value =
            _state.value.copy(
                selectedAudioStreamIndex = selectedAudio,
                selectedSubtitleStreamIndex = selectedSubtitle,
            )
    }

    fun onAction(action: EpisodeAction) {
        when (action) {
            is EpisodeAction.MarkAsPlayed -> {
                viewModelScope.launch {
                    repository.markAsPlayed(episodeId)
                    loadEpisode(episodeId)
                }
            }
            is EpisodeAction.UnmarkAsPlayed -> {
                viewModelScope.launch {
                    repository.markAsUnplayed(episodeId)
                    loadEpisode(episodeId)
                }
            }
            is EpisodeAction.MarkAsFavorite -> {
                viewModelScope.launch {
                    repository.markAsFavorite(episodeId)
                    loadEpisode(episodeId)
                }
            }
            is EpisodeAction.UnmarkAsFavorite -> {
                viewModelScope.launch {
                    repository.unmarkAsFavorite(episodeId)
                    loadEpisode(episodeId)
                }
            }
            is EpisodeAction.SelectAudioTrack -> {
                val episode = _state.value.episode ?: return
                TrackSelectionHelper.rememberAudioSelection(
                    streamIndex = action.streamIndex,
                    streams = _state.value.audioStreams,
                    itemScopeKey = TrackSelectionHelper.episodeScopeKey(episode.id),
                    seasonScopeKey = TrackSelectionHelper.seasonScopeKey(episode.seasonId),
                    appPreferences = appPreferences,
                )
                _state.value = _state.value.copy(selectedAudioStreamIndex = action.streamIndex)
            }
            is EpisodeAction.SelectSubtitleTrack -> {
                val episode = _state.value.episode ?: return
                TrackSelectionHelper.rememberSubtitleSelection(
                    streamIndex = action.streamIndex,
                    streams = _state.value.subtitleStreams,
                    itemScopeKey = TrackSelectionHelper.episodeScopeKey(episode.id),
                    seasonScopeKey = TrackSelectionHelper.seasonScopeKey(episode.seasonId),
                    appPreferences = appPreferences,
                )
                _state.value = _state.value.copy(selectedSubtitleStreamIndex = action.streamIndex)
            }
            else -> Unit
        }
    }
}
