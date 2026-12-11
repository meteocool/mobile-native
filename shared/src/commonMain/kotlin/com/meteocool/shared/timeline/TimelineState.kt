package com.meteocool.shared.timeline

import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarFrames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A radar product as the backend names it (`merged`, `hx`, `colmax`, ...). */
data class RadarProduct(val id: String) {
    companion object {
        val DEFAULT = RadarProduct("merged")
    }
}

/**
 * The one timeline the map and the forecast sheet share: which frames exist,
 * which one is on show, whether it plays, and which product the observed frames
 * come from. The map draws [shown]; the sheet drives [select], [play] and [pause].
 */
class TimelineState(private val scope: CoroutineScope) {
    private val _frames = MutableStateFlow(RadarFrames.EMPTY)
    val frames: StateFlow<RadarFrames> = _frames.asStateFlow()

    private val _selectedStep = MutableStateFlow<Long?>(null)

    /** The chosen step, or null to follow the newest observation as new frames arrive. */
    val selectedStep: StateFlow<Long?> = _selectedStep.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val _scrubbing = MutableStateFlow(false)

    /** Whether a finger is down on the chart or the slider, dragging the needle: the map then draws each step at once. */
    val scrubbing: StateFlow<Boolean> = _scrubbing.asStateFlow()

    private val _product = MutableStateFlow(RadarProduct.DEFAULT)
    val product: StateFlow<RadarProduct> = _product.asStateFlow()

    private val _archive = MutableStateFlow<RadarArchive.Window?>(null)

    /** The past window on show, or null for live. Its frames come in through [setFrames] like live ones. */
    val archive: StateFlow<RadarArchive.Window?> = _archive.asStateFlow()

    /** The frame on show: the selected step's, or the newest observation. */
    val shown: StateFlow<RadarFrame?> = combine(_frames, _selectedStep) { frames, step -> shownFrame(frames, step) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var player: Job? = null

    private var loader: (suspend (RadarFrame) -> Unit)? = null

    /** The earliest step playback runs through ([setPlayFrom]), or null for every frame. */
    var playFrom: Long? = null
        private set

    /**
     * The earliest step playback runs through, or null for every frame. The sheet sets it to the
     * first frame its chart can select, so a wrap lands where the chart's needle can show it
     * instead of on older frames the needle would sit pinned to the chart's edge for.
     */
    fun setPlayFrom(step: Long?) {
        playFrom = step
    }

    /**
     * What playback waits for before it moves on: [load] gets the frame after the one on show
     * while that one holds, and the step only comes once both the hold and the load are over.
     * So playback never runs ahead of what is loaded. Null plays on the clock alone.
     */
    fun setLoader(load: (suspend (RadarFrame) -> Unit)?) {
        loader = load
    }

    /** Notes that the needle is being dragged ([scrubbing]): set on touch down, cleared on release. */
    fun setScrubbing(active: Boolean) {
        _scrubbing.value = active
    }

    fun setFrames(frames: RadarFrames) {
        _frames.value = frames
        if (frames.frames.isEmpty()) pause()
    }

    /** Shows [step] and stops playback; null goes back to following the newest observation. */
    fun select(step: Long?) {
        pause()
        _selectedStep.value = step
    }

    fun selectProduct(product: RadarProduct) {
        _product.value = product
    }

    /** Opens a past [window], resting on its anchor; the map loads its frames. */
    fun openArchive(window: RadarArchive.Window) {
        pause()
        _frames.value = RadarFrames.EMPTY
        _archive.value = window
        _selectedStep.value = window.anchor
    }

    /** Goes back to live, following the newest observation. */
    fun closeArchive() {
        if (_archive.value == null) return
        pause()
        _frames.value = RadarFrames.EMPTY
        _archive.value = null
        _selectedStep.value = null
    }

    fun play() {
        if (_playing.value || _frames.value.frames.isEmpty()) return
        // Playing is gated and faded like any step, whatever a finger still holds.
        _scrubbing.value = false
        _playing.value = true
        player = scope.launch {
            while (true) {
                val frames = _frames.value.frames
                if (frames.isEmpty()) break
                val next = nextIndex(frames, shown.value?.step, playFrom)
                _selectedStep.value = frames[next].step
                val following = frames[nextIndex(frames, frames[next].step, playFrom)]
                coroutineScope {
                    loader?.let { load -> launch { load(following) } }
                    delay(if (next == frames.lastIndex) LAST_FRAME_MS else FRAME_MS)
                }
            }
            _playing.value = false
        }
    }

    fun pause() {
        player?.cancel()
        player = null
        _playing.value = false
    }

    fun toggle() = if (_playing.value) pause() else play()

    companion object {
        /** Each frame's time on screen, as core's playback (450 ms); playback also waits for the following frame. */
        const val FRAME_MS = 450L
        const val LAST_FRAME_MS = 1500L

        /**
         * The index playback shows after [current]: the next frame, or after the last one (or from a
         * frame before [playFrom], or an unknown one) the first frame at or after [playFrom]. With no frame
         * after [playFrom]'s, playback starts at the first frame.
         */
        fun nextIndex(frames: List<RadarFrame>, current: Long?, playFrom: Long?): Int {
            // A start on the last frame (or past it) would leave nothing to play: playback runs from the beginning.
            val first = playFrom?.let { from -> frames.indexOfFirst { it.step >= from }.takeIf { it in 0 until frames.lastIndex } } ?: 0
            val at = frames.indexOfFirst { it.step == current }
            return if (at < first || at >= frames.lastIndex) first else at + 1
        }

        /**
         * The order to fetch frames in, as core's `preloadOrder`: nearest [from] first, the later of two as
         * near, since playback and a flick both go forward.
         */
        fun preloadOrder(frames: List<RadarFrame>, from: Long): List<RadarFrame> =
            frames.sortedWith(compareBy<RadarFrame> { kotlin.math.abs(it.step - from) }.thenByDescending { it.step })

        fun shownFrame(frames: RadarFrames, step: Long?): RadarFrame? =
            step?.let { frames.at(it) } ?: frames.latest
    }
}
