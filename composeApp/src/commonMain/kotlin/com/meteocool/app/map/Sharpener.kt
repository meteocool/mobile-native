package com.meteocool.app.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.meteocool.app.map.Sharpening.Phase
import com.meteocool.shared.radar.RadarFrame
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Moves the frame resting on screen through its [Sharpening] phases, one [target] at a time, in [scope].
 *
 * A new target cancels the run before it, and the next run starts from the phase the cancelled one left [state] in:
 * a frame sharpened again resumes where it was (still loading waits on, half faded in or leaving fades in again), and
 * the one it replaces is let go the way its phase asks for. So no restart can leave a phase stuck, and the same target
 * asked for again (a zoom within the deep range) changes nothing. The deep variant waits for its tiles ([ready]) for
 * as long as it takes: the playback variant stays drawn under it until then, so a slow network never leaves holes.
 */
internal class Sharpener(
    private val scope: CoroutineScope,
    /** Returns once the map holds [RadarFrame]'s deep tiles where it draws now. */
    val ready: suspend (RadarFrame) -> Unit,
    private val isDrawn: (RadarFrame) -> Boolean,
    private val isHeld: (RadarFrame) -> Boolean,
    private val fade: Duration,
    private val rest: Duration,
    private val time: TimeSource = TimeSource.Monotonic,
    private val trace: (() -> String) -> Unit = {},
) {
    /** The frame that has its deep variant mounted, and how far it has come; null while every frame plays capped. */
    var state: Sharpening? by mutableStateOf(null)
        private set

    /** The frame to sharpen, null for none: the frame resting on screen, or null while playing or at the cap. */
    var target: RadarFrame? = null
        private set

    /**
     * The frame a late network's copy took over from ([adopt]), as it was: held under its copy while that fades in,
     * it stays drawn sharp for one fade, so the radar neither blinks nor turns blurry under the copy.
     */
    var releasing: Sharpening? by mutableStateOf(null)
        private set

    private var job: Job? = null
    private var releaseJob: Job? = null

    /** Sharpens [frame], or only lets the current one go if it is null. The target it already has changes nothing. */
    fun update(frame: RadarFrame?) {
        if (frame == target) return
        target = frame
        job?.cancel()
        job = scope.launch { drive(frame) }
    }

    /**
     * Sharpens [frame] at once, with no rest: a late network's copy of [from], the frame at rest, whose deep variant
     * was mounted and waited for with it, so it takes over sharp. Unless [deepReady], it goes on waiting for its
     * tiles. [from] stays drawn sharp ([releasing]) for one fade. Returns false, and changes nothing, once [from] is no
     * longer the target: the timeline played or the map zoomed out to the cap while the copy loaded.
     */
    fun adopt(frame: RadarFrame, from: RadarFrame, deepReady: Boolean): Boolean {
        if (target != from) return false
        target = frame
        job?.cancel()
        state?.takeIf { it.frame != frame && it.phase != Phase.LOADING }?.let { old ->
            trace { "deep-drop tile=${old.frame.tileId} phase=${old.phase} adopted=true" }
            releasing = old
            releaseJob?.cancel()
            releaseJob = scope.launch {
                delay(fade)
                releasing = null
            }
        }
        state = Sharpening(frame, if (deepReady) Phase.FADING else Phase.LOADING)
        job = scope.launch { drive(frame) }
        return true
    }

    private suspend fun drive(frame: RadarFrame?) {
        state?.takeIf { it.frame != frame }?.let { release(it) }
        frame ?: return
        val current = state
        if (current == null) {
            delay(rest)
            state = Sharpening(frame, Phase.LOADING)
            trace { "deep-mount tile=${frame.tileId} forecast=${frame.forecast}" }
        }
        if (state?.phase == Phase.LOADING) {
            val start = time.markNow()
            ready(frame)
            trace { "deep-shown tile=${frame.tileId} forecast=${frame.forecast} ms=${start.elapsedNow().inWholeMilliseconds}" }
        }
        if (state?.phase == Phase.SHARP) return
        state = Sharpening(frame, Phase.FADING)
        delay(fade)
        state = Sharpening(frame, Phase.SHARP)
    }

    /** Lets [current] go: a drawn frame shows its playback variant again first, a held one fades out with it. */
    private suspend fun release(current: Sharpening) {
        when {
            current.phase == Phase.LOADING -> Unit
            current.phase == Phase.LEAVING -> delay(fade)
            isDrawn(current.frame) -> {
                state = current.copy(phase = Phase.LEAVING)
                delay(fade)
            }
            isHeld(current.frame) -> delay(fade)
        }
        state = null
        trace { "deep-drop tile=${current.frame.tileId} phase=${current.phase}" }
    }
}

/**
 * Crossfades from one radar frame to the next, [fade] long. A crossfade cut short (a late network for the frame
 * fading in) runs to its end before the next one swaps: the frame under it would otherwise go while the one over it
 * is still half faded in.
 */
internal class Crossfade(private val fade: Duration, private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    private var end: ComparableTimeMark? = null

    /** Waits for the last crossfade's end if [waitForLast], runs [swap], and returns once this one has faded. */
    suspend fun run(waitForLast: Boolean = true, swap: () -> Unit) {
        if (waitForLast) end?.let { (-it.elapsedNow()).takeIf { left -> left.isPositive() }?.let { left -> delay(left) } }
        swap()
        end = time.markNow() + fade
        delay(fade)
    }
}
