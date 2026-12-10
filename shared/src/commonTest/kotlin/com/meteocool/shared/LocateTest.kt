package com.meteocool.shared

import com.meteocool.shared.map.Locate
import com.meteocool.shared.map.LocateState
import com.meteocool.shared.map.LocateStep
import kotlin.test.Test
import kotlin.test.assertEquals

class LocateTest {

    @Test
    fun `a press goes off active tracking and back off`() {
        assertEquals(LocateStep(LocateState.ACTIVE, focus = true), Locate.press(LocateState.OFF, permitted = true))
        assertEquals(LocateStep(LocateState.TRACKING, focus = true, zoom = true), Locate.press(LocateState.ACTIVE, permitted = true))
        assertEquals(LocateStep(LocateState.OFF), Locate.press(LocateState.TRACKING, permitted = true))
    }

    @Test
    fun `without permission the press asks for it first`() {
        assertEquals(LocateStep(LocateState.OFF, requestPermission = true), Locate.press(LocateState.OFF, permitted = false))
    }

    @Test
    fun `entering the map asks for nothing`() {
        assertEquals(LocateStep(LocateState.OFF), Locate.enter(permitted = false))
        assertEquals(LocateStep(LocateState.ACTIVE), Locate.enter(permitted = true))
    }

    @Test
    fun `moving the map by hand stops following only`() {
        assertEquals(LocateState.ACTIVE, Locate.gesture(LocateState.TRACKING))
        assertEquals(LocateState.ACTIVE, Locate.gesture(LocateState.ACTIVE))
        assertEquals(LocateState.OFF, Locate.gesture(LocateState.OFF))
    }
}
