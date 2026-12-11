package com.meteocool.app.map

import com.meteocool.app.map.Sharpening.Phase
import com.meteocool.shared.radar.RadarFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * [Sharpener]: whatever restarts it, the frame at rest comes through to [Phase.SHARP] or is let go, and its playback
 * variant is never hidden before the deep tiles are in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharpenerTest {
    private val a = RadarFrame(1, "a", 1, false)
    private val b = RadarFrame(2, "b", 2, false)
    private var drawn: RadarFrame? = a
    private var held: RadarFrame? = null
    private val gates = HashMap<RadarFrame, CompletableDeferred<Unit>>()

    private fun gate(frame: RadarFrame) = gates.getOrPut(frame) { CompletableDeferred() }

    private fun TestScope.sharpener() = Sharpener(
        backgroundScope,
        ready = { gate(it).await() },
        isDrawn = { it == drawn },
        isHeld = { it == held },
        fade = FADE,
        rest = REST,
        time = testScheduler.timeSource,
    )

    private fun TestScope.after(time: kotlin.time.Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun TestScope.sharpened(): Sharpener = sharpener().also {
        gate(a).complete(Unit)
        it.update(a)
        after(REST + FADE)
        assertEquals(Sharpening(a, Phase.SHARP), it.state)
    }

    @Test
    fun `it rests, loads, fades in and then draws sharp`() = runTest {
        val sharpener = sharpener()
        sharpener.update(a)
        runCurrent()
        assertNull(sharpener.state, "not before the needle has rested")
        after(REST)
        assertEquals(Phase.LOADING, sharpener.state?.phase)
        gate(a).complete(Unit)
        runCurrent()
        assertEquals(Phase.FADING, sharpener.state?.phase)
        after(FADE)
        assertEquals(Phase.SHARP, sharpener.state?.phase)
    }

    @Test
    fun `a zoom within the deep range while loading does not stop it`() = runTest {
        val sharpener = sharpener()
        sharpener.update(a)
        after(REST)
        assertEquals(Phase.LOADING, sharpener.state?.phase)
        // Pinched from z9 to z10: the same target.
        sharpener.update(a)
        gate(a).complete(Unit)
        after(FADE)
        assertEquals(Sharpening(a, Phase.SHARP), sharpener.state)
    }

    @Test
    fun `played and paused again within the fade, it fades in again rather than staying half left`() = runTest {
        val sharpener = sharpened()
        sharpener.update(null)
        runCurrent()
        assertEquals(Phase.LEAVING, sharpener.state?.phase)
        after(FADE / 2)
        sharpener.update(a)
        runCurrent()
        assertEquals(Phase.FADING, sharpener.state?.phase)
        after(FADE)
        assertEquals(Sharpening(a, Phase.SHARP), sharpener.state)
    }

    @Test
    fun `played on, it shows the playback variant first and then lets the deep one go`() = runTest {
        val sharpener = sharpened()
        sharpener.update(null)
        runCurrent()
        assertEquals(Phase.LEAVING, sharpener.state?.phase)
        after(FADE)
        assertNull(sharpener.state)
    }

    @Test
    fun `restarted while fading in, it still ends sharp`() = runTest {
        val sharpener = sharpener()
        gate(a).complete(Unit)
        sharpener.update(a)
        after(REST)
        assertEquals(Phase.FADING, sharpener.state?.phase)
        // Zoomed out to the cap and back in at once.
        sharpener.update(null)
        runCurrent()
        sharpener.update(a)
        after(FADE)
        assertEquals(Sharpening(a, Phase.SHARP), sharpener.state)
    }

    @Test
    fun `however long its tiles take, the deep variant never takes over before they are in`() = runTest {
        val sharpener = sharpener()
        sharpener.update(a)
        after(REST + 30.seconds)
        assertEquals(Phase.LOADING, sharpener.state?.phase, "the playback variant stays drawn")
        gate(a).complete(Unit)
        after(FADE)
        assertEquals(Phase.SHARP, sharpener.state?.phase)
    }

    @Test
    fun `stepped on, the sharp frame is held while the next one fades in, then that one sharpens`() = runTest {
        val sharpener = sharpened()
        drawn = b
        held = a
        sharpener.update(b)
        runCurrent()
        assertEquals(Sharpening(a, Phase.SHARP), sharpener.state, "held as it is under the next frame")
        after(FADE)
        assertNull(sharpener.state)
        held = null
        after(REST)
        assertEquals(Sharpening(b, Phase.LOADING), sharpener.state)
        gate(b).complete(Unit)
        after(FADE)
        assertEquals(Sharpening(b, Phase.SHARP), sharpener.state)
    }

    @Test
    fun `a late network's copy taken over with its deep tiles in fades in at once, with no rest`() = runTest {
        val sharpener = sharpened()
        val late = a.copy(networkTileIds = listOf("be-1"))
        drawn = late
        held = a
        assertTrue(sharpener.adopt(late, from = a, deepReady = true))
        assertEquals(Sharpening(late, Phase.FADING), sharpener.state)
        assertEquals(Sharpening(a, Phase.SHARP), sharpener.releasing, "the old copy stays sharp under it")
        sharpener.update(late)
        after(FADE)
        assertEquals(Sharpening(late, Phase.SHARP), sharpener.state)
        assertNull(sharpener.releasing)
    }

    @Test
    fun `a late network's copy is not sharpened once the timeline played while it loaded`() = runTest {
        val sharpener = sharpened()
        val late = a.copy(networkTileIds = listOf("be-1"))
        sharpener.update(null)
        runCurrent()
        drawn = late
        held = a
        assertFalse(sharpener.adopt(late, from = a, deepReady = true))
        assertNull(sharpener.target)
        assertNull(sharpener.releasing)
        after(FADE)
        assertNull(sharpener.state, "the frame at rest is let go, the copy never sharpened")
    }

    @Test
    fun `a late network's copy whose deep tiles are not in yet waits for them`() = runTest {
        val sharpener = sharpened()
        val late = a.copy(networkTileIds = listOf("be-1"))
        drawn = late
        assertTrue(sharpener.adopt(late, from = a, deepReady = false))
        after(10.seconds)
        assertEquals(Sharpening(late, Phase.LOADING), sharpener.state)
        gate(late).complete(Unit)
        after(FADE)
        assertEquals(Sharpening(late, Phase.SHARP), sharpener.state)
    }

    @Test
    fun `a crossfade cut short runs to its end before the next one swaps`() = runTest {
        val crossfade = Crossfade(FADE, testScheduler.timeSource)
        val swaps = mutableListOf<Pair<String, Long>>()
        val first = launch { crossfade.run { swaps += "a" to testScheduler.currentTime } }
        after(FADE / 4)
        first.cancel()
        launch { crossfade.run { swaps += "b" to testScheduler.currentTime } }
        advanceUntilIdle()
        assertEquals(listOf("a" to 0L, "b" to FADE.inWholeMilliseconds), swaps)
    }

    @Test
    fun `without waiting for the last crossfade, the next one swaps at once`() = runTest {
        val crossfade = Crossfade(FADE, testScheduler.timeSource)
        val swaps = mutableListOf<Long>()
        val first = launch { crossfade.run(waitForLast = false) { swaps += testScheduler.currentTime } }
        after(FADE / 4)
        first.cancel()
        launch { crossfade.run(waitForLast = false) { swaps += testScheduler.currentTime } }
        advanceUntilIdle()
        assertEquals(listOf(0L, FADE.inWholeMilliseconds / 4), swaps)
    }

    private companion object {
        val FADE = 200.milliseconds
        val REST = 150.milliseconds
    }
}
