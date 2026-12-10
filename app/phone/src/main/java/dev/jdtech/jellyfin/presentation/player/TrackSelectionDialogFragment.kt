package dev.jdtech.jellyfin.presentation.player

import android.app.Dialog
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import androidx.media3.common.C
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.jdtech.jellyfin.player.local.R
import dev.jdtech.jellyfin.player.local.domain.getTrackNames
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel
import java.lang.IllegalStateException
import java.util.Locale

class TrackSelectionDialogFragment(
    private val type: @C.TrackType Int,
    private val viewModel: PlayerViewModel,
) : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val titleResource =
            when (type) {
                C.TRACK_TYPE_AUDIO -> R.string.select_audio_track
                C.TRACK_TYPE_TEXT -> R.string.select_subtitle_track
                else -> throw IllegalStateException("TrackType must be AUDIO or TEXT")
            }
        if (
            type == C.TRACK_TYPE_AUDIO &&
                viewModel.isCurrentItemTranscoding() &&
                viewModel.getCurrentAudioStreams().isNotEmpty()
        ) {
            val audioStreams = viewModel.getCurrentAudioStreams()
            val selectedIndex = viewModel.getSelectedAudioStreamIndex()
            val selectedPos = audioStreams.indexOfFirst { it.index == selectedIndex }
            val checkedItem = if (selectedPos >= 0) selectedPos else 0
            return activity?.let { activity ->
                val builder = MaterialAlertDialogBuilder(activity)
                builder.setTitle(getString(titleResource))
                builder.setSingleChoiceItems(
                    audioStreams.map { it.displayTitle }.toTypedArray(),
                    checkedItem,
                ) { dialog, which ->
                    viewModel.selectTranscodeAudioStream(audioStreams[which].index)
                    dialog.dismiss()
                }
                builder.create()
            } ?: throw IllegalStateException("Activity cannot be null")
        }

        val tracksGroups =
            viewModel.player.currentTracks.groups.filter { it.type == type && it.isSupported }
        return activity?.let { activity ->
            val builder = MaterialAlertDialogBuilder(activity)
            if (type == C.TRACK_TYPE_TEXT) {
                builder.setCustomTitle(createSubtitleHeaderView(getString(titleResource)))
            } else {
                builder.setTitle(getString(titleResource))
            }
            builder.setSingleChoiceItems(
                arrayOf(getString(R.string.none)) +
                    tracksGroups.getTrackNames(), // Add "None" at the top of the list
                tracksGroups.indexOfFirst { it.isSelected } +
                    1, // Add 1 to the index to account for the "None" item
            ) { dialog, which ->
                viewModel.switchToTrack(
                    type,
                    which - 1, // Minus 1 to get the correct group without the "None" item. "None"
                    // becomes -1
                )
                dialog.dismiss()
            }
            builder.create()
        } ?: throw IllegalStateException("Activity cannot be null")
    }

    private fun createSubtitleHeaderView(title: String): View {
        val context = requireContext()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(20), dp(24), dp(4))
            }

        val titleView =
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.DEFAULT_BOLD
            }
        root.addView(titleView)

        val offsetContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, 0)
            }

        val labelView =
            TextView(context).apply {
                text = getString(R.string.subtitle_offset)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
        offsetContainer.addView(labelView)

        val offsetRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            }

        val offsetValueView =
            TextView(context).apply {
                text = formatOffset(viewModel.uiState.value.subtitleOffsetMs)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(52)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener {
                    viewModel.resetSubtitleOffset()
                    text = formatOffset(viewModel.uiState.value.subtitleOffsetMs)
                }
            }

        fun makeStepButton(label: String, deltaMs: Long): MaterialButton {
            return MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(34)
                minimumHeight = dp(34)
                insetTop = 0
                insetBottom = 0
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener {
                    viewModel.adjustSubtitleOffsetMs(deltaMs)
                    offsetValueView.text = formatOffset(viewModel.uiState.value.subtitleOffsetMs)
                }
            }
        }

        offsetRow.addView(makeStepButton("-0.5s", -500L))
        offsetRow.addView(makeStepButton("-0.1s", -100L))
        offsetRow.addView(offsetValueView)
        offsetRow.addView(makeStepButton("+0.1s", 100L))
        offsetRow.addView(makeStepButton("+0.5s", 500L))

        offsetContainer.addView(offsetRow)
        root.addView(offsetContainer)
        return root
    }

    private fun formatOffset(offsetMs: Long): String {
        return if (offsetMs == 0L) {
            "0.0s"
        } else {
            String.format(Locale.US, "%+.1fs", offsetMs / 1000.0)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Fix for hiding the system bars on API < 30
        activity?.window?.let {
            WindowCompat.getInsetsController(it, it.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}
