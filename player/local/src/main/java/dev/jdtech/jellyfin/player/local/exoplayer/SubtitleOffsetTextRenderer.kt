package dev.jdtech.jellyfin.player.local.exoplayer

import android.os.Handler
import android.os.Looper
import android.os.Message
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.CuesWithTiming
import java.io.IOException

/**
 * Custom text renderer for pre-parsed `application/x-media3-cues` tracks that keeps a sliding
 * history of decoded cues so live subtitle time offsets (both positive and negative, including
 * while paused or seeking backwards) apply immediately without dropping cues or seeking the player.
 *
 * Positive offsets delay subtitles (making them appear later relative to video); negative offsets
 * advance subtitles (making them appear earlier).
 */
@OptIn(UnstableApi::class)
internal class SubtitleOffsetTextRenderer(
    private val output: TextOutput,
    outputLooper: Looper?,
    private val subtitleOffsetUsProvider: () -> Long,
) : BaseRenderer(C.TRACK_TYPE_TEXT), Handler.Callback {

    private val outputHandler: Handler? = outputLooper?.let { Handler(it, this) }
    private val cueDecoder = CueDecoder()
    private val cueDecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private val formatHolder = FormatHolder()
    private val cuesHistory = ArrayList<CuesWithTiming>()

    private var streamFormat: Format? = null
    private var currentStream: SampleStream? = null
    private var currentMediaPeriodId: MediaSource.MediaPeriodId? = null
    private var cueReplacementBehavior: Int = Format.CUE_REPLACEMENT_BEHAVIOR_MERGE
    private var lastVideoPositionUs: Long = C.TIME_UNSET
    private var lastRenderedCues: List<Cue>? = null
    private var inputStreamEnded: Boolean = false
    private var outputStreamEnded: Boolean = false

    override fun getName(): String = TAG

    override fun supportsFormat(format: Format): Int {
        return if (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) {
            RendererCapabilities.create(
                if (format.cryptoType == C.CRYPTO_TYPE_NONE) {
                    C.FORMAT_HANDLED
                } else {
                    C.FORMAT_UNSUPPORTED_DRM
                },
            )
        } else {
            RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
        }
    }

    override fun onStreamChanged(
        formats: Array<Format>,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        val newFormat = formats[0]
        val newStream = getStream()
        if (
            newFormat != streamFormat ||
                mediaPeriodId != currentMediaPeriodId ||
                newStream !== currentStream
        ) {
            cuesHistory.clear()
            lastRenderedCues = null
        }
        streamFormat = newFormat
        currentStream = newStream
        currentMediaPeriodId = mediaPeriodId
        cueReplacementBehavior = newFormat.cueReplacementBehavior
        inputStreamEnded = false
        outputStreamEnded = false
    }

    override fun onPositionReset(
        positionUs: Long,
        joining: Boolean,
        sampleStreamIsResetToKeyFrame: Boolean,
    ) {
        lastVideoPositionUs = positionUs
        inputStreamEnded = false
        outputStreamEnded = false
        lastRenderedCues = null
        val targetTimeUs = computeTargetTimeUs(positionUs)
        emitCuesIfChanged(targetTimeUs, positionUs)
    }

    override fun onDisabled() {
        cuesHistory.clear()
        streamFormat = null
        currentStream = null
        currentMediaPeriodId = null
        lastVideoPositionUs = C.TIME_UNSET
        lastRenderedCues = null
        inputStreamEnded = false
        outputStreamEnded = false
        clearOutput()
    }

    override fun handleMessage(messageType: Int, message: Any?) {
        if (messageType == MSG_REFRESH_SUBTITLE_OFFSET) {
            outputStreamEnded = false
            if (lastVideoPositionUs != C.TIME_UNSET && streamFormat != null) {
                val targetTimeUs = computeTargetTimeUs(lastVideoPositionUs)
                readAheadCues(lastVideoPositionUs, targetTimeUs)
                emitCuesIfChanged(targetTimeUs, lastVideoPositionUs)
            }
        } else {
            super.handleMessage(messageType, message)
        }
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        lastVideoPositionUs = positionUs
        if (outputStreamEnded) {
            return
        }

        val targetTimeUs = computeTargetTimeUs(positionUs)
        readAheadCues(positionUs, targetTimeUs)
        pruneOldCues(positionUs)
        emitCuesIfChanged(targetTimeUs, positionUs)

        if (inputStreamEnded && !hasCueChangeAfter(targetTimeUs)) {
            outputStreamEnded = true
        }
    }

    override fun isEnded(): Boolean = outputStreamEnded

    override fun isReady(): Boolean {
        if (streamFormat == null) {
            return true
        }
        if (
            lastVideoPositionUs != C.TIME_UNSET &&
                hasCueChangeAfter(computeTargetTimeUs(lastVideoPositionUs))
        ) {
            return true
        }
        return try {
            maybeThrowStreamError()
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun computeTargetTimeUs(videoPositionUs: Long): Long {
        return (videoPositionUs - subtitleOffsetUsProvider()).coerceAtLeast(0L)
    }

    private fun shouldDeferEndOfStream(videoPositionUs: Long): Boolean {
        val streamEndUs = getStreamEndPositionUs()
        val positionInPeriodUs = videoPositionUs - getStreamOffsetUs()
        return streamEndUs == C.TIME_UNSET ||
            positionInPeriodUs < streamEndUs - MAX_READ_AHEAD_DURATION_US
    }

    private fun readAheadCues(videoPositionUs: Long, targetTimeUs: Long) {
        val readHorizonUs = maxOf(videoPositionUs, targetTimeUs) + MAX_READ_AHEAD_DURATION_US
        while (!inputStreamEnded) {
            val peekResult =
                readSource(
                    formatHolder,
                    cueDecoderInputBuffer,
                    SampleStream.FLAG_PEEK or SampleStream.FLAG_OMIT_SAMPLE_DATA,
                )
            when (peekResult) {
                C.RESULT_NOTHING_READ -> {
                    if (!cueDecoderInputBuffer.isEndOfStream) {
                        return
                    }
                    if (shouldDeferEndOfStream(videoPositionUs)) {
                        return
                    }
                }
                C.RESULT_BUFFER_READ -> {
                    if (!cueDecoderInputBuffer.isEndOfStream) {
                        if (readHorizonUs < cueDecoderInputBuffer.timeUs) {
                            return
                        }
                    } else if (shouldDeferEndOfStream(videoPositionUs)) {
                        return
                    }
                }
                C.RESULT_FORMAT_READ -> Unit
                else -> return
            }

            when (readSource(formatHolder, cueDecoderInputBuffer, /* readFlags= */ 0)) {
                C.RESULT_BUFFER_READ -> {
                    if (cueDecoderInputBuffer.isEndOfStream) {
                        inputStreamEnded = true
                        return
                    }
                    cueDecoderInputBuffer.flip()
                    val cueData = cueDecoderInputBuffer.data
                    if (cueData != null) {
                        val decoded =
                            cueDecoder.decode(
                                cueDecoderInputBuffer.timeUs,
                                cueData.array(),
                                cueData.arrayOffset(),
                                cueData.limit(),
                            )
                        insertCueSorted(decoded)
                    }
                    cueDecoderInputBuffer.clear()
                }
                C.RESULT_FORMAT_READ -> {
                    formatHolder.format?.let {
                        streamFormat = it
                        cueReplacementBehavior = it.cueReplacementBehavior
                    }
                }
                else -> return
            }
        }
    }

    private fun insertCueSorted(cues: CuesWithTiming) {
        if (cues.startTimeUs == C.TIME_UNSET) return
        for (i in cuesHistory.lastIndex downTo 0) {
            val existing = cuesHistory[i]
            if (
                existing.startTimeUs == cues.startTimeUs &&
                    existing.durationUs == cues.durationUs &&
                    existing.cues == cues.cues
            ) {
                return
            }
            if (cues.startTimeUs >= existing.startTimeUs) {
                cuesHistory.add(i + 1, cues)
                return
            }
        }
        cuesHistory.add(0, cues)
    }

    private fun pruneOldCues(videoPositionUs: Long) {
        val minKeepTimeUs = videoPositionUs - HISTORY_WINDOW_US
        var removeCount = 0
        for (i in cuesHistory.indices) {
            val entry = cuesHistory[i]
            val effectiveEndUs =
                when {
                    entry.endTimeUs != C.TIME_UNSET -> entry.endTimeUs
                    i + 1 < cuesHistory.size -> cuesHistory[i + 1].startTimeUs
                    else -> Long.MAX_VALUE
                }
            if (effectiveEndUs < minKeepTimeUs) {
                removeCount++
            } else {
                break
            }
        }
        if (removeCount > 0) {
            cuesHistory.subList(0, removeCount).clear()
        }
    }

    private fun resolveCuesAt(targetTimeUs: Long): List<Cue> {
        if (cuesHistory.isEmpty()) return emptyList()
        if (cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE) {
            var matchIndex = -1
            for (i in cuesHistory.lastIndex downTo 0) {
                if (cuesHistory[i].startTimeUs <= targetTimeUs) {
                    matchIndex = i
                    break
                }
            }
            if (matchIndex < 0) return emptyList()
            val entry = cuesHistory[matchIndex]
            return if (entry.endTimeUs == C.TIME_UNSET || targetTimeUs < entry.endTimeUs) {
                entry.cues
            } else {
                emptyList()
            }
        }

        val activeEntries = ArrayList<CuesWithTiming>()
        for (entry in cuesHistory) {
            if (entry.startTimeUs > targetTimeUs) break
            if (entry.endTimeUs == C.TIME_UNSET || targetTimeUs < entry.endTimeUs) {
                activeEntries.add(entry)
            }
        }
        if (activeEntries.isEmpty()) return emptyList()
        if (activeEntries.size == 1) return activeEntries[0].cues

        activeEntries.sortWith(
            compareBy<CuesWithTiming> { it.startTimeUs }.thenByDescending { it.durationUs },
        )
        val result = ArrayList<Cue>()
        for (entry in activeEntries) {
            result.addAll(entry.cues)
        }
        return result
    }

    private fun hasCueChangeAfter(targetTimeUs: Long): Boolean {
        for (entry in cuesHistory) {
            if (entry.startTimeUs > targetTimeUs) return true
            if (entry.endTimeUs != C.TIME_UNSET && entry.endTimeUs > targetTimeUs) return true
        }
        return false
    }

    private fun emitCuesIfChanged(targetTimeUs: Long, videoPositionUs: Long) {
        val activeCues = resolveCuesAt(targetTimeUs)
        if (activeCues == lastRenderedCues) return
        lastRenderedCues = activeCues
        val presentationTimeUs =
            if (videoPositionUs != C.TIME_UNSET) {
                (videoPositionUs - getStreamOffsetUs()).coerceAtLeast(0L)
            } else {
                0L
            }
        postCueGroup(CueGroup(activeCues, presentationTimeUs))
    }

    private fun clearOutput() {
        val presentationTimeUs =
            if (lastVideoPositionUs != C.TIME_UNSET) {
                (lastVideoPositionUs - getStreamOffsetUs()).coerceAtLeast(0L)
            } else {
                0L
            }
        postCueGroup(CueGroup(emptyList(), presentationTimeUs))
    }

    private fun postCueGroup(cueGroup: CueGroup) {
        if (outputHandler != null) {
            outputHandler.obtainMessage(MSG_UPDATE_OUTPUT, cueGroup).sendToTarget()
        } else {
            invokeUpdateOutputInternal(cueGroup)
        }
    }

    override fun handleMessage(msg: Message): Boolean {
        return when (msg.what) {
            MSG_UPDATE_OUTPUT -> {
                invokeUpdateOutputInternal(msg.obj as CueGroup)
                true
            }
            else -> false
        }
    }

    @Suppress("DEPRECATION")
    private fun invokeUpdateOutputInternal(cueGroup: CueGroup) {
        output.onCues(cueGroup.cues)
        output.onCues(cueGroup)
    }

    companion object {
        const val MSG_REFRESH_SUBTITLE_OFFSET = Renderer.MSG_CUSTOM_BASE + 101
        private const val TAG = "SubtitleOffsetTextRenderer"
        private const val MSG_UPDATE_OUTPUT = 1
        private const val MAX_READ_AHEAD_DURATION_US = 2_000_000L
        private const val HISTORY_WINDOW_US = 70_000_000L
    }
}
