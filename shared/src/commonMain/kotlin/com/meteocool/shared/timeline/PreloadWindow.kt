package com.meteocool.shared.timeline

import com.meteocool.shared.radar.RadarFrame

/**
 * Which radar frames to have ready, and in what order: a window counted in frames and limited by bytes.
 *
 * Pure planning, nothing here fetches. While playing, the window is the loop in playback order after the
 * frame on screen, so the next frames come first; while paused it is the nearest frames on both sides.
 * The window is cut where the byte budget runs out, never skipping a frame to fit a later one.
 */
object PreloadWindow {
    /**
     * The frames right after the one on screen that playback waits for while playing. [order] puts them
     * first, so the window loads them first; [plan] does not cut at this count, it only documents how
     * far ahead the playback gate looks (one step, plus the one after it while that step is drawn).
     */
    const val AHEAD_PLAYING = 2

    /** The most frames preloaded around a paused one: the nearest ones on both sides. */
    const val AROUND_PAUSED = 4

    /**
     * The share of the composed tile cache preloading may fill, so the tiles of the frame on screen are
     * not pushed out by frames still ahead. The preloader's byte budget is this share of the cache.
     */
    const val PRELOAD_SHARE = 0.75

    /** What the textures of mounted frames may take: core's figure for a phone. */
    const val TEXTURE_BUDGET = 48L * 1024 * 1024

    /** One mounted tile's texture: a 512 px RGBA tile. */
    const val TILE_TEXTURE_BYTES = 512L * 512 * 4

    const val MIN_MOUNTED = 3
    const val MAX_MOUNTED = 6

    /**
     * What the textures of mounted frames may take while playing, so a whole loop stays mounted and no frame is
     * mounted again (and asked for again) each time round: 128 MiB holds a 29-frame loop at 4 tiles in view, and 21
     * frames at 6. Past it, the frames played longest ago are dropped, as while paused.
     */
    const val PLAYING_TEXTURE_BUDGET = 128L * 1024 * 1024

    /** The frames to keep or load, in the order to load them, and how many may stay mounted. */
    data class Plan(val frames: List<RadarFrame>, val mounted: Int)

    /**
     * The window for the frame at [at]: [order] cut to what [budgetBytes] holds, by [sizeOf] each frame's
     * estimated bytes, and [mounted] frames for [tilesInView] tiles per frame.
     */
    fun plan(
        frames: List<RadarFrame>,
        at: Long,
        playing: Boolean,
        playFrom: Long?,
        budgetBytes: Long,
        tilesInView: Int,
        sizeOf: (RadarFrame) -> Long,
        textureBudget: Long = TEXTURE_BUDGET,
    ): Plan {
        val limit = if (playing) frames.size else AROUND_PAUSED
        var left = budgetBytes
        val kept = ArrayList<RadarFrame>()
        for (frame in order(frames, at, playing, playFrom)) {
            if (kept.size == limit) break
            val bytes = sizeOf(frame).coerceAtLeast(0)
            if (bytes > left) break
            left -= bytes
            kept += frame
        }
        return Plan(kept, mounted(textureBudget, tilesInView))
    }

    /**
     * Every frame but the one at [at], in the order it is wanted. Playing: the loop after it, as playback
     * steps ([TimelineState.nextIndex]), wrapping at the end to [playFrom]; frames before [playFrom] that
     * playback never reaches are left out. Paused: nearest first, the later frame first on a tie.
     */
    fun order(frames: List<RadarFrame>, at: Long, playing: Boolean, playFrom: Long?): List<RadarFrame> {
        if (!playing) {
            return TimelineState.preloadOrder(frames, at).filter { it.step != at }
        }
        val loop = ArrayList<RadarFrame>()
        val seen = HashSet<Int>()
        var step = at
        while (frames.isNotEmpty()) {
            val next = TimelineState.nextIndex(frames, step, playFrom)
            if (!seen.add(next)) break
            if (frames[next].step != at) loop += frames[next]
            step = frames[next].step
        }
        return loop
    }

    /** How many frames of a window of bytes [budgetBytes] fit at [frameBytes] each; 0 for less than one. */
    fun fit(budgetBytes: Long, frameBytes: Long): Int {
        if (frameBytes <= 0) return Int.MAX_VALUE
        val frames = budgetBytes.coerceAtLeast(0) / frameBytes
        return frames.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** The frames that may stay mounted in the map for [tilesInView] tiles each, from [textureBudget]: 3 to 6. */
    /**
     * How many frames may stay mounted while a loop of [loopFrames] plays: every one of them (plus one for a late copy
     * of a frame, mounted beside it), as far as [textureBudget] holds [tilesInView] tiles per frame, and never fewer
     * than while paused.
     */
    fun mountedWhilePlaying(loopFrames: Int, tilesInView: Int, textureBudget: Long = PLAYING_TEXTURE_BUDGET): Int {
        val paused = mounted(TEXTURE_BUDGET, tilesInView)
        if (tilesInView <= 0) return paused
        val fits = textureBudget / (tilesInView * TILE_TEXTURE_BYTES)
        return minOf(loopFrames + 1L, fits).coerceAtLeast(paused.toLong()).toInt()
    }

    fun mounted(textureBudget: Long, tilesInView: Int): Int {
        if (tilesInView <= 0) return MAX_MOUNTED
        val frames = textureBudget / (tilesInView * TILE_TEXTURE_BYTES)
        return frames.coerceIn(MIN_MOUNTED.toLong(), MAX_MOUNTED.toLong()).toInt()
    }
}
