package dev.jdtech.jellyfin.player.local.exoplayer

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.text.TextRenderer

/**
 * Wraps [TextRenderer] to apply a live subtitle time offset in microseconds during rendering and
 * position resets.
 *
 * Positive offsets delay subtitles (making them appear later relative to video); negative offsets
 * advance subtitles (making them appear earlier).
 */
@OptIn(UnstableApi::class)
internal class SubtitleOffsetTextRenderer(
    delegate: TextRenderer,
    private val subtitleOffsetUsProvider: () -> Long,
) : ForwardingRenderer(delegate) {

    private var currentStreamOffsetUs: Long = 0L

    private fun adjustPositionUs(positionUs: Long): Long {
        val offsetUs = subtitleOffsetUsProvider()
        if (offsetUs == 0L) return positionUs
        return (positionUs - offsetUs).coerceAtLeast(currentStreamOffsetUs)
    }

    override fun enable(
        configuration: RendererConfiguration,
        formats: Array<Format>,
        stream: SampleStream,
        positionUs: Long,
        joining: Boolean,
        mayRenderStartOfStream: Boolean,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        currentStreamOffsetUs = offsetUs
        super.enable(
            configuration,
            formats,
            stream,
            adjustPositionUs(positionUs),
            joining,
            mayRenderStartOfStream,
            startPositionUs,
            offsetUs,
            mediaPeriodId,
        )
    }

    override fun replaceStream(
        formats: Array<Format>,
        stream: SampleStream,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        currentStreamOffsetUs = offsetUs
        super.replaceStream(formats, stream, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
        super.resetPosition(adjustPositionUs(positionUs), sampleStreamIsResetToKeyFrame)
    }

    override fun supportsResetPositionWithoutKeyFrameReset(positionUs: Long): Boolean {
        return super.supportsResetPositionWithoutKeyFrameReset(adjustPositionUs(positionUs))
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(adjustPositionUs(positionUs), elapsedRealtimeUs)
    }
}
