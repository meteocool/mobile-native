package com.meteocool.shared

import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.FrameReadiness.Progress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class FrameReadinessTest {
    private fun progress(
        expected: Set<String> = setOf("a", "b"),
        delivered: Set<String> = emptySet(),
        waiting: Int = 0,
        sinceAsk: Duration? = null,
        sinceDelivery: Duration? = null,
        sinceMount: Duration? = 1000.milliseconds,
    ) = Progress(expected, delivered, waiting, sinceAsk, sinceDelivery, sinceMount)

    @Test
    fun readyOnceEveryExpectedTileIsDeliveredAndDrawn() {
        assertTrue(FrameReadiness.ready(progress(delivered = setOf("a", "b", "c"), sinceAsk = 60.milliseconds, sinceDelivery = 60.milliseconds)))
    }

    @Test
    fun notReadyWhileTheMapWaitsForATile() {
        assertFalse(FrameReadiness.ready(progress(delivered = setOf("a", "b"), waiting = 1, sinceAsk = 1.milliseconds, sinceDelivery = 500.milliseconds)))
    }

    @Test
    fun notReadyRightAfterADelivery() {
        // MapLibre still decodes the last tile.
        assertFalse(FrameReadiness.ready(progress(delivered = setOf("a", "b"), sinceAsk = 10.milliseconds, sinceDelivery = 10.milliseconds)))
    }

    @Test
    fun notReadyWithATileMissingUntilTheMapGoesQuiet() {
        val missing = progress(delivered = setOf("a"), sinceDelivery = 100.milliseconds)
        assertFalse(FrameReadiness.ready(missing.copy(sinceAsk = 100.milliseconds)))
        // It no longer asks for "b": a place from before a pan.
        assertTrue(FrameReadiness.ready(missing.copy(sinceAsk = FrameReadiness.QUIET)))
    }

    @Test
    fun aFrameTheMapAsksNothingOfIsReadyAfterAWhile() {
        assertFalse(FrameReadiness.ready(progress(sinceMount = 100.milliseconds)))
        assertTrue(FrameReadiness.ready(progress(sinceMount = FrameReadiness.SILENT)))
        // Nothing expected (no place known yet) and nothing asked: the same.
        assertTrue(FrameReadiness.ready(progress(expected = emptySet(), sinceMount = FrameReadiness.SILENT)))
    }

    @Test
    fun aFrameNotMountedIsNeverReady() {
        assertFalse(FrameReadiness.ready(progress(delivered = setOf("a", "b"), sinceDelivery = 1000.milliseconds, sinceMount = null)))
    }
}
