package com.meteocool.app.map

import kotlin.test.Test
import kotlin.test.assertEquals

/** [RadarPaint]: a frame fades in over the one under it, and leaves at once. */
class RadarPaintTest {
    @Test
    fun `a frame drawn fades in to the radar opacity`() {
        assertEquals(RadarPaint(0.9, 200, 200), RadarPaint.of(Look.VISIBLE, 0.9, fadeMs = 200, tileFadeMs = 200))
    }

    @Test
    fun `a frame hidden or mounted ahead changes at once, so the old frame never fades out under the new one`() {
        assertEquals(RadarPaint(0.0, 0, 200), RadarPaint.of(Look.HIDDEN, 0.9, fadeMs = 200, tileFadeMs = 200))
        assertEquals(RadarPaint(AHEAD_OPACITY, 0, 200), RadarPaint.of(Look.AHEAD, 0.9, fadeMs = 200, tileFadeMs = 200))
    }

    @Test
    fun `while playing tiles appear without their own fade`() {
        assertEquals(0, RadarPaint.of(Look.VISIBLE, 0.9, fadeMs = 200, tileFadeMs = 0).tileFadeMs)
    }
}
