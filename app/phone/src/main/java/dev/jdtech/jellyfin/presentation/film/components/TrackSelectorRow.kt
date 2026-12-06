package dev.jdtech.jellyfin.presentation.film.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.models.SelectableMediaStream
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.settings.domain.AppPreferences

private enum class TrackSheetType {
    AUDIO,
    SUBTITLE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackSelectorRow(
    audioStreams: List<SelectableMediaStream>,
    subtitleStreams: List<SelectableMediaStream>,
    selectedAudioStreamIndex: Int?,
    selectedSubtitleStreamIndex: Int?,
    onSelectAudioTrack: (Int) -> Unit,
    onSelectSubtitleTrack: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (audioStreams.isEmpty() && subtitleStreams.isEmpty()) return

    var activeSheet by remember { mutableStateOf<TrackSheetType?>(null) }

    val selectedAudioLabel =
        audioStreams.firstOrNull { it.streamIndex == selectedAudioStreamIndex }?.label
            ?: audioStreams.firstOrNull()?.label
            ?: stringResource(CoreR.string.none)

    val selectedSubtitleLabel =
        when {
            subtitleStreams.isEmpty() -> stringResource(CoreR.string.none)
            selectedSubtitleStreamIndex == AppPreferences.SUBTITLE_OFF ->
                stringResource(CoreR.string.none)
            selectedSubtitleStreamIndex != null ->
                subtitleStreams.firstOrNull { it.streamIndex == selectedSubtitleStreamIndex }?.label
                    ?: stringResource(CoreR.string.subtitle)
            else -> stringResource(CoreR.string.subtitle)
        }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
    ) {
        TrackSelectorPill(
            iconRes = CoreR.drawable.ic_speaker,
            label = selectedAudioLabel,
            enabled = audioStreams.isNotEmpty(),
            onClick = { activeSheet = TrackSheetType.AUDIO },
            modifier = Modifier.weight(1f),
        )
        TrackSelectorPill(
            iconRes = CoreR.drawable.ic_closed_caption,
            label = selectedSubtitleLabel,
            enabled = subtitleStreams.isNotEmpty(),
            onClick = { activeSheet = TrackSheetType.SUBTITLE },
            modifier = Modifier.weight(1f),
        )
    }

    activeSheet?.let { sheetType ->
        val sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            )
        val isAudio = sheetType == TrackSheetType.AUDIO
        val title =
            stringResource(
                if (isAudio) CoreR.string.select_audio_track
                else CoreR.string.select_subtitle_track,
            )
        val streams = if (isAudio) audioStreams else subtitleStreams
        val currentSelection =
            if (isAudio) selectedAudioStreamIndex else selectedSubtitleStreamIndex

        ModalBottomSheet(onDismissRequest = { activeSheet = null }, sheetState = sheetState) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier =
                        Modifier.padding(
                            horizontal = MaterialTheme.spacings.medium,
                            vertical = MaterialTheme.spacings.small,
                        ),
                )
                LazyColumn(
                    contentPadding =
                        PaddingValues(
                            start = MaterialTheme.spacings.medium,
                            end = MaterialTheme.spacings.medium,
                            bottom = MaterialTheme.spacings.default,
                        ),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                ) {
                    if (!isAudio) {
                        item(key = "subtitle_none") {
                            TrackOptionRow(
                                label = stringResource(CoreR.string.none),
                                selected = currentSelection == AppPreferences.SUBTITLE_OFF,
                                onClick = {
                                    onSelectSubtitleTrack(AppPreferences.SUBTITLE_OFF)
                                    activeSheet = null
                                },
                            )
                        }
                    }
                    items(items = streams, key = { it.streamIndex }) { stream ->
                        TrackOptionRow(
                            label = stream.label,
                            selected = currentSelection == stream.streamIndex,
                            onClick = {
                                if (isAudio) {
                                    onSelectAudioTrack(stream.streamIndex)
                                } else {
                                    onSelectSubtitleTrack(stream.streamIndex)
                                }
                                activeSheet = null
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackSelectorPill(
    @DrawableRes iconRes: Int,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(CoreR.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    },
            )
        }
    }
}

@Composable
private fun TrackOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color =
            if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    painter = painterResource(CoreR.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            } else {
                Spacer(modifier = Modifier.size(20.dp))
            }
        }
    }
}
