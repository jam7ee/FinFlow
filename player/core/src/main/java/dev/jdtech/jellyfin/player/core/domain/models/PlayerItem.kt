package dev.jdtech.jellyfin.player.core.domain.models

import android.os.Parcelable
import java.util.UUID
import kotlinx.parcelize.Parcelize

@Parcelize
data class PlayerItem(
    val name: String,
    val itemId: UUID,
    val mediaSourceId: String,
    val playbackPosition: Long,
    val mediaSourceUri: String = "",
    val parentIndexNumber: Int? = null,
    val indexNumber: Int? = null,
    val indexNumberEnd: Int? = null,
    val externalSubtitles: List<ExternalSubtitle> = emptyList(),
    val chapters: List<PlayerChapter> = emptyList(),
    val trickplayInfo: TrickplayInfo? = null,
    val playSessionId: String? = null,
    val isTranscoding: Boolean = false,
    val isLocal: Boolean = false,
    val sourceBitrate: Int? = null,
    val audioStreams: List<PlayerAudioStream> = emptyList(),
    val selectedAudioStreamIndex: Int? = null,
    val seasonId: UUID? = null,
    val selectedSubtitleStreamIndex: Int? = null,
    val embeddedAudioStreamIndices: List<Int> = emptyList(),
    val embeddedSubtitleStreamIndices: List<Int> = emptyList(),
    val audioTrackSignatures: Map<Int, String> = emptyMap(),
    val subtitleTrackSignatures: Map<Int, String> = emptyMap(),
) : Parcelable {
    val subtitleOffsetKey: String
        get() = if (seasonId != null) "season_$seasonId" else "movie_$itemId"
}
