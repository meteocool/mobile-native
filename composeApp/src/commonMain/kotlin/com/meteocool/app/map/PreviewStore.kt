package com.meteocool.app.map

import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The preview images of the frames ([PreviewImage]), one per frame signature, the most recently used kept within
 * [maxBytes]. Counted as kept, palette indices and colours, not as the bitmaps they become when shown: only the one
 * on show is ever a bitmap. An image made for a view the map has left ([PreviewImage.fits]) is not answered, and is
 * replaced when the frame's image for the new view comes.
 */
internal class PreviewStore(private val maxBytes: Long = MAX_BYTES) {
    /** [signature]'s image if it serves [view]; counts as a use. */
    fun get(signature: String, view: PreviewPlan.View): PreviewImage? = synchronized(lock) {
        val image = images[signature]?.takeIf { it.fits(signature, view) } ?: return null
        images.remove(signature)
        images[signature] = image
        image
    }

    /** Whether [signature]'s image serves [view], without counting as a use: the preloader asks this of every frame. */
    fun has(signature: String, view: PreviewPlan.View): Boolean = synchronized(lock) {
        images[signature]?.fits(signature, view) == true
    }

    fun put(image: PreviewImage) = synchronized(lock) {
        images.remove(image.signature)?.let { bytes -= it.bytes }
        images[image.signature] = image
        bytes += image.bytes
        while (bytes > maxBytes && images.size > 1) {
            val oldest = images.keys.first()
            images.remove(oldest)?.let { bytes -= it.bytes }
        }
    }

    /** What the images kept cost, in bytes. */
    val size: Long get() = synchronized(lock) { bytes }

    private val lock = SynchronizedObject()
    private val images = LinkedHashMap<String, PreviewImage>()
    private var bytes = 0L

    companion object {
        /**
         * 8 MB. A Germany z6 image on a phone is about 64 KB, so this is every frame of the timeline in about two
         * views; a view close to the preview zoom is at most [PreviewImage.MAX_PIXELS], 128 KB, and still 60 frames.
         */
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}
