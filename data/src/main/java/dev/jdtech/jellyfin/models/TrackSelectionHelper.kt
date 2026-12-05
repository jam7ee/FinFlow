package dev.jdtech.jellyfin.models

import dev.jdtech.jellyfin.settings.domain.AppPreferences
import java.util.UUID
import org.jellyfin.sdk.model.api.MediaStreamType

data class SelectableMediaStream(
    val streamIndex: Int,
    val label: String,
    val language: String,
    val codec: String,
    val title: String,
    val channelLayout: String?,
    val isExternal: Boolean,
    val ordinalInType: Int,
) {
    val signature: String
        get() =
            "$ordinalInType\u001F${language.lowercase()}\u001F${codec.lowercase()}\u001F$isExternal\u001F$title"
}

object TrackSelectionHelper {

    fun movieScopeKey(movieId: UUID): String = "movie_$movieId"

    fun episodeScopeKey(episodeId: UUID): String = "episode_$episodeId"

    fun seasonScopeKey(seasonId: UUID): String = "season_$seasonId"

    fun primarySource(sources: List<FindroidSource>): FindroidSource? {
        return sources.firstOrNull { it.type == FindroidSourceType.LOCAL } ?: sources.firstOrNull()
    }

    fun audioStreams(source: FindroidSource?): List<SelectableMediaStream> {
        if (source == null) return emptyList()
        var ordinal = 0
        return source.mediaStreams
            .filter { it.type == MediaStreamType.AUDIO }
            .mapNotNull { stream ->
                val effectiveIndex =
                    when {
                        stream.index >= 0 -> stream.index
                        source.type == FindroidSourceType.LOCAL -> ordinal
                        else -> return@mapNotNull null
                    }
                val currentOrdinal = ordinal++
                SelectableMediaStream(
                    streamIndex = effectiveIndex,
                    label = formatStreamLabel(stream),
                    language = stream.language,
                    codec = stream.codec,
                    title = stream.title,
                    channelLayout = stream.channelLayout,
                    isExternal = stream.isExternal,
                    ordinalInType = currentOrdinal,
                )
            }
    }

    fun subtitleStreams(source: FindroidSource?): List<SelectableMediaStream> {
        if (source == null) return emptyList()
        var ordinal = 0
        return source.mediaStreams
            .filter { it.type == MediaStreamType.SUBTITLE }
            .mapNotNull { stream ->
                val effectiveIndex =
                    when {
                        stream.index >= 0 -> stream.index
                        source.type == FindroidSourceType.LOCAL -> ordinal
                        else -> return@mapNotNull null
                    }
                val currentOrdinal = ordinal++
                SelectableMediaStream(
                    streamIndex = effectiveIndex,
                    label = formatStreamLabel(stream),
                    language = stream.language,
                    codec = stream.codec,
                    title = stream.title,
                    channelLayout = stream.channelLayout,
                    isExternal = stream.isExternal,
                    ordinalInType = currentOrdinal,
                )
            }
    }

    fun formatStreamLabel(stream: FindroidMediaStream): String {
        val displayTitle = stream.displayTitle?.trim()?.ifEmpty { null }
        if (displayTitle != null) return displayTitle

        val parts =
            listOfNotNull(
                stream.title.trim().ifEmpty { null },
                stream.language.trim().ifEmpty { null },
                stream.codec.trim().ifEmpty { null }?.uppercase(),
                stream.channelLayout?.trim()?.ifEmpty { null },
            )
        return parts.distinct().joinToString(" - ").ifBlank { "Track" }
    }

    fun resolveInitialAudioIndex(
        source: FindroidSource?,
        streams: List<SelectableMediaStream>,
        itemScopeKey: String,
        seasonScopeKey: String?,
        appPreferences: AppPreferences,
    ): Int? {
        if (streams.isEmpty()) return null

        val rememberedItemIndex = appPreferences.getRememberedAudioStreamIndex(itemScopeKey)
        if (rememberedItemIndex != null && streams.any { it.streamIndex == rememberedItemIndex }) {
            return rememberedItemIndex
        }

        if (seasonScopeKey != null) {
            val seasonSig = appPreferences.getRememberedAudioSignature(seasonScopeKey)
            if (seasonSig != null) {
                matchBySignature(streams, seasonSig)?.let {
                    return it.streamIndex
                }
            }
        }

        val defaultIndex = source?.defaultAudioStreamIndex
        if (defaultIndex != null && streams.any { it.streamIndex == defaultIndex }) {
            return defaultIndex
        }

        val preferredLang =
            appPreferences.getValue(appPreferences.preferredAudioLanguage)?.trim()?.lowercase()
        if (!preferredLang.isNullOrEmpty()) {
            streams
                .firstOrNull { stream ->
                    stream.language.equals(preferredLang, ignoreCase = true) ||
                        preferredLang.startsWith(stream.language.lowercase()) &&
                            stream.language.isNotBlank()
                }
                ?.let {
                    return it.streamIndex
                }
        }

        return streams.firstOrNull()?.streamIndex
    }

    fun resolveInitialSubtitleIndex(
        source: FindroidSource?,
        streams: List<SelectableMediaStream>,
        itemScopeKey: String,
        seasonScopeKey: String?,
        appPreferences: AppPreferences,
    ): Int? {
        val rememberedItemIndex = appPreferences.getRememberedSubtitleStreamIndex(itemScopeKey)
        if (rememberedItemIndex != null) {
            if (rememberedItemIndex == AppPreferences.SUBTITLE_OFF) {
                return AppPreferences.SUBTITLE_OFF
            }
            if (streams.any { it.streamIndex == rememberedItemIndex }) {
                return rememberedItemIndex
            }
        }

        if (seasonScopeKey != null) {
            val seasonSig = appPreferences.getRememberedSubtitleSignature(seasonScopeKey)
            if (seasonSig == AppPreferences.TRACK_SIGNATURE_OFF) {
                return AppPreferences.SUBTITLE_OFF
            }
            if (seasonSig != null) {
                matchBySignature(streams, seasonSig)?.let {
                    return it.streamIndex
                }
            }
        }

        val defaultIndex = source?.defaultSubtitleStreamIndex
        if (defaultIndex != null) {
            if (defaultIndex < 0) return AppPreferences.SUBTITLE_OFF
            if (streams.any { it.streamIndex == defaultIndex }) return defaultIndex
        }

        val preferredLang =
            appPreferences.getValue(appPreferences.preferredSubtitleLanguage)?.trim()?.lowercase()
        if (!preferredLang.isNullOrEmpty() && streams.isNotEmpty()) {
            streams
                .firstOrNull { stream ->
                    stream.language.equals(preferredLang, ignoreCase = true) ||
                        preferredLang.startsWith(stream.language.lowercase()) &&
                            stream.language.isNotBlank()
                }
                ?.let {
                    return it.streamIndex
                }
        }

        return null
    }

    fun rememberAudioSelection(
        streamIndex: Int,
        streams: List<SelectableMediaStream>,
        itemScopeKey: String,
        seasonScopeKey: String?,
        appPreferences: AppPreferences,
    ) {
        val matched = streams.firstOrNull { it.streamIndex == streamIndex } ?: return
        appPreferences.setRememberedAudioStreamIndex(itemScopeKey, matched.streamIndex)
        if (seasonScopeKey != null) {
            appPreferences.setRememberedAudioSignature(seasonScopeKey, matched.signature)
        }
    }

    fun rememberSubtitleSelection(
        streamIndex: Int,
        streams: List<SelectableMediaStream>,
        itemScopeKey: String,
        seasonScopeKey: String?,
        appPreferences: AppPreferences,
    ) {
        if (streamIndex == AppPreferences.SUBTITLE_OFF) {
            appPreferences.setRememberedSubtitleStreamIndex(
                itemScopeKey,
                AppPreferences.SUBTITLE_OFF,
            )
            if (seasonScopeKey != null) {
                appPreferences.setRememberedSubtitleSignature(
                    seasonScopeKey,
                    AppPreferences.TRACK_SIGNATURE_OFF,
                )
            }
            return
        }

        val matched = streams.firstOrNull { it.streamIndex == streamIndex } ?: return
        appPreferences.setRememberedSubtitleStreamIndex(itemScopeKey, matched.streamIndex)
        if (seasonScopeKey != null) {
            appPreferences.setRememberedSubtitleSignature(seasonScopeKey, matched.signature)
        }
    }

    private fun matchBySignature(
        streams: List<SelectableMediaStream>,
        signature: String,
    ): SelectableMediaStream? {
        if (streams.isEmpty()) return null
        streams
            .firstOrNull { it.signature == signature }
            ?.let {
                return it
            }

        val parts = signature.split('\u001F')
        if (parts.size < 5) return null
        val targetLang = parts[1]
        val targetCodec = parts[2]
        val targetIsExternal = parts[3].toBooleanStrictOrNull()
        val targetTitle = parts[4]

        streams
            .firstOrNull { stream ->
                stream.language.equals(targetLang, ignoreCase = true) &&
                    stream.codec.equals(targetCodec, ignoreCase = true) &&
                    (targetIsExternal == null || stream.isExternal == targetIsExternal) &&
                    stream.title == targetTitle
            }
            ?.let {
                return it
            }

        if (targetLang.isNotBlank()) {
            streams
                .firstOrNull { stream ->
                    stream.language.equals(targetLang, ignoreCase = true) &&
                        (targetIsExternal == null || stream.isExternal == targetIsExternal)
                }
                ?.let {
                    return it
                }
        }

        return null
    }
}
