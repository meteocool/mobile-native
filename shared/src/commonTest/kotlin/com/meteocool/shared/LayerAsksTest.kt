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
}
