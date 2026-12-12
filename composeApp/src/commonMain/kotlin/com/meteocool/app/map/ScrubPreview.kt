package com.meteocool.app.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.RadarFrame
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What a drag along the timeline shows: each frame the needle crosses as its preview image ([PreviewImage]), one image
 * swap on the map's preview layer, and the sharp frame only once the needle rests.
 *
 * [step] is called for each frame the needle reaches, and cancelled by the next one. It shows the frame's image
 * ([SCRUBBING]); once the needle has stayed [rest] on it ([RESTING]), it mounts the frame and waits for its tiles
 * ([sharpen]), draws it ([draw]) and takes the image away after [handover], when the map has drawn the frame under
 * it ([IDLE]). A step that comes before the sharp frame is in goes back to images. A frame with no image yet is not
 * covered: [step] answers false and the caller draws it as it is.
 *
 * While [covering], the radar layers are hidden, so the frame drawn before the drag doesn't show through the image.
 */
internal class ScrubPreview(
    private val imageOf: (RadarFrame) -> PreviewImage?,
    private val show: (PreviewImage?) -> Unit,
    private val sharpen: suspend (RadarFrame) -> Unit,
    private val draw: (RadarFrame) -> Unit,
    private val rest: Duration = REST,
    private val handover: Duration = HANDOVER,
    private val trace: (String) -> Unit = {},
) {
    enum class State { IDLE, SCRUBBING, RESTING }

    var state by mutableStateOf(State.IDLE)
        private set

    /** An image is on the map in place of the radar: the radar layers are hidden. */
    var covering by mutableStateOf(false)
        private set

    /**
     * Shows [frame] as its image, then, if the needle rests on it, the sharp frame. False, with nothing shown, when
     * [frame] has no image: the caller draws it as before.
     */
    suspend fun step(frame: RadarFrame): Boolean {
        val image = imageOf(frame) ?: run {
            uncover()
            return false
        }
        show(image)
        covering = true
        state = State.SCRUBBING
        trace("scrub-preview tile=${frame.tileId} px=${image.width}x${image.height}")
        delay(rest)
        state = State.RESTING
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        sharpen(frame)
        draw(frame)
        covering = false
        trace("scrub-sharp tile=${frame.tileId} ms=${start.elapsedNow().inWholeMilliseconds}")
        delay(handover)
        show(null)
        state = State.IDLE
        return true
    }

    /** Takes the image away and shows the radar again, if an image is up: a step drawn some other way. */
    fun uncover() {
        if (!covering && state == State.IDLE) return
        covering = false
        show(null)
        state = State.IDLE
    }

    companion object {
        /** How long the needle stays on a frame before it counts as resting there and the sharp frame is loaded. */
        const val REST_MS = 80L
        val REST = REST_MS.milliseconds

        /** How long the image stays over the sharp frame just drawn: the map's next frame or two, so no gap shows. */
        val HANDOVER = 50.milliseconds
    }
}
