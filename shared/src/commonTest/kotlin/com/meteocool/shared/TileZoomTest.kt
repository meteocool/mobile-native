package com.meteocool.shared

import com.meteocool.shared.radar.tileZoomOf
import kotlin.test.Test
import kotlin.test.assertEquals

class TileZoomTest {
    @Test
    fun theTileZoomIsTheCameraZoomRoundedHalfUp() {
        assertEquals(8, tileZoomOf(8.0))
        assertEquals(8, tileZoomOf(8.3))
        assertEquals(8, tileZoomOf(8.49))
        assertEquals(9, tileZoomOf(8.5))
        assertEquals(9, tileZoomOf(8.7))
        assertEquals(9, tileZoomOf(9.0))
    }
}
