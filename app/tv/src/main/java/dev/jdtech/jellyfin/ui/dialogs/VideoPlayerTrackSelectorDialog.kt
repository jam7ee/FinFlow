package dev.jdtech.jellyfin.ui.dialogs

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.player.local.R as PlayerLocalR
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import java.util.Locale

data class TvSelectionOption(
    val label: String,
    val selected: Boolean,
    val enabled: Boolean = true,
)

fun formatSubtitleOffset(offsetMs: Long): String {
    return if (offsetMs == 0L) {
        "0.0s"
    } else {
        String.format(Locale.US, "%+.1fs", offsetMs / 1000.0)
    }
}

@Composable
fun TvSelectionDialog(
    title: String,
    options: List<TvSelectionOption>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val focusRequester = remember { FocusRequester() }
    val initialFocusIndex =
        remember(options) {
            options.indexOfFirst { it.selected && it.enabled }.takeIf { it >= 0 }
                ?: options.indexOfFirst { it.enabled }.coerceAtLeast(0)
        }

    LaunchedEffect(options.size) {
        if (options.isNotEmpty()) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(min = 380.dp, max = 520.dp).heightIn(max = 460.dp),
        ) {
            Column(modifier = Modifier.padding(MaterialTheme.spacings.medium)) {
                Text(text = title, style = MaterialTheme.typography.headlineMedium)
                if (headerContent != null) {
                    Spacer(modifier = Modifier.height(MaterialTheme.spacings.small))
                    headerContent()
                }
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.medium))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                    contentPadding = PaddingValues(vertical = MaterialTheme.spacings.extraSmall),
                ) {
                    itemsIndexed(options) { index, option ->
                        val itemModifier =
                            if (index == initialFocusIndex) {
                                Modifier.fillMaxWidth().focusRequester(focusRequester)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        Surface(
                            onClick = { onSelect(index) },
                            enabled = option.enabled,
                            shape =
                                ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                            colors =
                                ClickableSurfaceDefaults.colors(
                                    containerColor = Color.Transparent,
                                    focusedContainerColor =
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    disabledContainerColor = Color.Transparent,
                                ),
                            border =
                                ClickableSurfaceDefaults.border(
                                    focusedBorder =
                                        Border(
                                            BorderStroke(3.dp, Color.White),
                                            shape = RoundedCornerShape(8.dp),
                                        ),
                                ),
                            scale = ClickableSurfaceScale.None,
                            modifier = itemModifier,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .padding(
                                            horizontal = MaterialTheme.spacings.small,
                                            vertical = MaterialTheme.spacings.extraSmall,
                                        ),
                            ) {
                                RadioButton(
                                    selected = option.selected,
                                    onClick = null,
                                    enabled = option.enabled,
                                )
                                Spacer(modifier = Modifier.width(MaterialTheme.spacings.medium))
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color =
                                        if (option.enabled) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                        },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TvSubtitleOffsetBar(
    offsetMs: Long,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sliderPillFocusRequester = remember { FocusRequester() }

    BackHandler { onDismiss() }

    LaunchedEffect(Unit) { runCatching { sliderPillFocusRequester.requestFocus() } }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
        modifier =
            modifier
                .background(color = Color(0xE614161B), shape = RoundedCornerShape(16.dp))
                .padding(
                    horizontal = MaterialTheme.spacings.large,
                    vertical = MaterialTheme.spacings.medium,
                ),
    ) {
        Text(
            text =
                stringResource(
                    PlayerLocalR.string.subtitle_offset_value,
                    formatSubtitleOffset(offsetMs),
                ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
        Text(
            text = stringResource(CoreR.string.subtitle_offset_tv_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.72f),
        )
        Surface(
            onClick = onReset,
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
            colors =
                ClickableSurfaceDefaults.colors(
                    containerColor = Color.White.copy(alpha = 0.12f),
                    focusedContainerColor = Color.White.copy(alpha = 0.2f),
                ),
            border =
                ClickableSurfaceDefaults.border(
                    focusedBorder =
                        Border(
                            BorderStroke(2.dp, Color.White),
                            shape = RoundedCornerShape(10.dp),
                        ),
                ),
            scale = ClickableSurfaceScale.None,
            modifier =
                Modifier.focusRequester(sliderPillFocusRequester).onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                        when (keyEvent.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT -> {
                                onAdjust(-PlayerViewModel.SUBTITLE_OFFSET_STEP_MS)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT -> {
                                onAdjust(PlayerViewModel.SUBTITLE_OFFSET_STEP_MS)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                },
        ) {
            Text(
                text = "◀  ${formatSubtitleOffset(offsetMs)}  ▶",
                style = MaterialTheme.typography.titleLarge,
                color = if (offsetMs != 0L) Color(0xFF90CAF9) else Color.White,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { onAdjust(-500L) }) { Text(text = "-0.5s") }
            OutlinedButton(onClick = { onAdjust(-100L) }) { Text(text = "-0.1s") }
            OutlinedButton(onClick = onReset) {
                Text(text = stringResource(PlayerLocalR.string.subtitle_offset_reset))
            }
            OutlinedButton(onClick = { onAdjust(100L) }) { Text(text = "+0.1s") }
            OutlinedButton(onClick = { onAdjust(500L) }) { Text(text = "+0.5s") }
            Button(onClick = onDismiss) {
                Text(text = stringResource(PlayerLocalR.string.subtitle_offset_done))
            }
        }
    }
}

@Preview
@Composable
private fun TvSelectionDialogPreview() {
    FindroidTheme {
        TvSelectionDialog(
            title = "Select audio track",
            options =
                listOf(
                    TvSelectionOption(label = "English - flac", selected = true),
                    TvSelectionOption(label = "Japanese - flac", selected = false),
                    TvSelectionOption(
                        label = "English - truehd",
                        selected = false,
                        enabled = false,
                    ),
                ),
            onSelect = {},
            onDismiss = {},
        )
    }
}
