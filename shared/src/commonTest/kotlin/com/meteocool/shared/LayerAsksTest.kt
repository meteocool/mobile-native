package com.meteocool.shared

import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.FrameReadiness.Progress
import com.meteocool.shared.radar.LayerAsks
import com.meteocool.shared.radar.LayerAsks.Layer
import com.meteocool.shared.radar.LayerAsks.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlin.time.TestTimeSource

@OptIn(ExperimentalTime::class)
class LayerAsksTest {
    private val time = TestTimeSource()
    private val asks = LayerAsks(time)
    private val z7 = listOf(Place("7/1/1", 7), Place("7/1/2", 7))

    private fun progress(expected: List<Place> = z7): Progress = LayerAsks.progress(listOf(Layer(asks, expected)))

    private fun askAndAnswerZ7() {
        z7.forEach { asks.asked(it.url, 7) }
        time.plusAssign(100.milliseconds)
        z7.forEach { asks.answered(it.url) }
    }

    @Test
    fun readyOnceTheDeepestTilesAreInEvenThoughLowerZoomAsksWait() {
        z7.forEach { asks.asked(it.url, 7) }
        asks.asked("3/0/0", 3)
        time.plusAssign(100.milliseconds)
        z7.forEach { asks.answered(it.url) }
        time.plusAssign(500.milliseconds)
        // A parent asked as the fallback of a tile with no content, late and still waiting.
        asks.asked("6/0/0", 6)
        time.plusAssign(FrameReadiness.DRAW)

        val progress = progress(z7 + Place("6/0/0", 6) + Place("3/0/0", 3))

        assertEquals(
            Progress(
                expected = setOf("7/1/1", "7/1/2"),
                delivered = setOf("7/1/1", "7/1/2"),
                waiting = 0,
                sinceAsk = 650.milliseconds,
                sinceDelivery = 550.milliseconds,
                sinceMount = 650.milliseconds,
            ),
            progress,
        )
        assertTrue(FrameReadiness.ready(progress))
    }

    @Test
    fun readyAfterQuietWhenTheLowerZoomsAreStillWaiting() {
        askAndAnswerZ7()
        asks.asked("3/0/0", 3)
        time.plusAssign(FrameReadiness.QUIET)

        assertTrue(FrameReadiness.ready(progress(z7 + Place("9/9/9", 7))))
    }

    @Test
    fun aDeepestAskThatWasDroppedBlocksNeitherWaitingNorExpected() {
        asks.asked("7/1/1", 7)
        asks.asked("7/1/2", 7)
        time.plusAssign(100.milliseconds)
        asks.answered("7/1/1")
        asks.dropped("7/1/2")
        time.plusAssign(FrameReadiness.DRAW)

        val progress = progress()

        assertEquals(setOf("7/1/1"), progress.expected)
        assertEquals(0, progress.waiting)
        assertTrue(FrameReadiness.ready(progress))
    }

    @Test
    fun aDroppedUrlIsExpectedAgainOnceItIsAskedAgain() {
        asks.asked("7/1/1", 7)
        asks.dropped("7/1/1")
        asks.asked("7/1/1", 7)

        val progress = progress(listOf(Place("7/1/1", 7)))

        assertEquals(setOf("7/1/1"), progress.expected)
        assertEquals(1, progress.waiting)
    }

    @Test
    fun countingMovesToADeeperZoomOnceItIsAsked() {
        asks.asked("3/0/0", 3)
        time.plusAssign(100.milliseconds)
        asks.answered("3/0/0")
        val before = progress(listOf(Place("3/0/0", 3), Place("7/1/1", 7)))
        assertEquals(setOf("3/0/0"), before.expected)
        assertEquals(setOf("3/0/0"), before.delivered)

        asks.asked("7/1/1", 7)
        val progress = progress(listOf(Place("3/0/0", 3), Place("7/1/1", 7)))

        assertEquals(Progress(setOf("7/1/1"), emptySet(), 1, 0.milliseconds, null, 100.milliseconds), progress)
        assertFalse(FrameReadiness.ready(progress))
    }

    @Test
    fun expectedIsFilteredToTheDeepestExpectedZoomWhileNothingWasAsked() {
        val progress = progress(listOf(Place("3/0/0", 3), Place("7/1/1", 7), Place("6/0/0", 6)))

        assertEquals(Progress(setOf("7/1/1"), emptySet(), 0, null, null, 0.milliseconds), progress)
    }

    @Test
    fun aLayerNotMountedIsNotReady() {
        val progress = LayerAsks.progress(listOf(Layer(asks, z7), Layer(null, listOf(Place("7/2/2", 7)))))

        assertNull(progress.sinceMount)
        assertEquals(setOf("7/1/1", "7/1/2", "7/2/2"), progress.expected)
        assertFalse(FrameReadiness.ready(progress))
    }

    @Test
    fun layersAreCountedEachAtTheirOwnDeepestZoom() {
        val other = LayerAsks(time)
        asks.asked("7/1/1", 7)
        asks.asked("3/0/0", 3)
        other.asked("5/1/1", 5)
        time.plusAssign(10.milliseconds)
        other.answered("5/1/1")

        val progress = LayerAsks.progress(listOf(Layer(asks, listOf(Place("7/1/1", 7))), Layer(other, listOf(Place("5/1/1", 5)))))

        assertEquals(Progress(setOf("7/1/1", "5/1/1"), setOf("5/1/1"), 1, 10.milliseconds, 0.milliseconds, 10.milliseconds), progress)
    }

    @Test
    fun countingFollowsAZoomOutAfterRezoom() {
        val z9 = listOf(Place("9/1/1", 9), Place("9/1/2", 9))
        val z6 = Place("6/0/0", 6)
        z9.forEach { asks.asked(it.url, 9) }
        time.plusAssign(100.milliseconds)
        z9.forEach { asks.answered(it.url) }
        time.plusAssign(500.milliseconds)
        asks.rezoom()
        // The user zoomed out: the map asks for z6, and its prefetch for z2.
        asks.asked(z6.url, 6)
        asks.asked("2/0/0", 2)
        time.plusAssign(FrameReadiness.DRAW)

        val waiting = progress(z9 + z6)

        assertEquals(Progress(setOf("6/0/0"), emptySet(), 1, 50.milliseconds, null, 50.milliseconds), waiting)
        assertFalse(FrameReadiness.ready(waiting))

        asks.answered(z6.url)
        time.plusAssign(FrameReadiness.DRAW)

        assertTrue(FrameReadiness.ready(progress(z9 + z6)))
    }

    @Test
    fun aLowerAskThatComesLateAfterRezoomIsStillLeftOut() {
        val z6 = listOf(Place("6/0/0", 6), Place("6/0/1", 6))
        asks.asked("9/1/1", 9)
        time.plusAssign(100.milliseconds)
        asks.answered("9/1/1")
        asks.rezoom()
        z6.forEach { asks.asked(it.url, 6) }
        time.plusAssign(100.milliseconds)
        z6.forEach { asks.answered(it.url) }
        time.plusAssign(500.milliseconds)
        asks.asked("5/0/0", 5)
        time.plusAssign(FrameReadiness.DRAW)

        val progress = progress(z6 + Place("5/0/0", 5))

        assertEquals(setOf("6/0/0", "6/0/1"), progress.expected)
        assertEquals(0, progress.waiting)
        assertTrue(FrameReadiness.ready(progress))
    }

    @Test
    fun aLayerAskedNothingSinceRezoomIsNotReadyFromTheOldDeliveries() {
        askAndAnswerZ7()
        time.plusAssign(FrameReadiness.QUIET)
        assertTrue(FrameReadiness.ready(progress()))

        asks.rezoom()

        val progress = progress()
        assertEquals(Progress(setOf("7/1/1", "7/1/2"), emptySet(), 0, null, null, 0.milliseconds), progress)
        assertFalse(FrameReadiness.ready(progress))

        time.plusAssign(FrameReadiness.SILENT)
        assertTrue(FrameReadiness.ready(progress()))
    }

    @Test
    fun aLayerMountedAgainAfterItsRecordWentIsNotReadyUntilDeliveredAgain() {
        askAndAnswerZ7()
        time.plusAssign(FrameReadiness.DRAW)
        assertTrue(FrameReadiness.ready(progress()))

        // The layer left the map and its record with it: nothing to read until it is mounted again.
        val gone = LayerAsks.progress(listOf(Layer(null, z7)))
        assertNull(gone.sinceMount)
        assertFalse(FrameReadiness.ready(gone))

        val remounted = LayerAsks(time)
        val fresh = LayerAsks.progress(listOf(Layer(remounted, z7)))
        assertEquals(Progress(setOf("7/1/1", "7/1/2"), emptySet(), 0, null, null, 0.milliseconds), fresh)
        assertFalse(FrameReadiness.ready(fresh))

        z7.forEach { remounted.asked(it.url, 7) }
        time.plusAssign(100.milliseconds)
        z7.forEach { remounted.answered(it.url) }
        time.plusAssign(FrameReadiness.DRAW)
        assertTrue(FrameReadiness.ready(LayerAsks.progress(listOf(Layer(remounted, z7)))))
    }

    @Test
    fun aNewRecordAfterReactivationIsNotReadyFromTheOldDeliveries() {
        askAndAnswerZ7()
        time.plusAssign(FrameReadiness.QUIET)
        assertTrue(FrameReadiness.ready(progress()))

        // The frame was hidden, and is active again: the layer starts a new record, and the map may ask for nothing.
        val reactivated = LayerAsks(time)
        val fresh = LayerAsks.progress(listOf(Layer(reactivated, z7)))
        assertEquals(Progress(setOf("7/1/1", "7/1/2"), emptySet(), 0, null, null, 0.milliseconds), fresh)
        assertFalse(FrameReadiness.ready(fresh))

        // Asked nothing: ready after SILENT, not held to the cap.
        time.plusAssign(FrameReadiness.SILENT)
        assertTrue(FrameReadiness.ready(LayerAsks.progress(listOf(Layer(reactivated, z7)))))
    }
}
