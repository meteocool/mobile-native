package com.meteocool.app.map

import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [PreviewStore]: the most recently used images within the budget, and asking without using. */
class PreviewStoreTest {
    private val view = PreviewPlan.View(10.4, 51.2, 6.0, 411.0, 923.0)

    private fun image(signature: String) = PreviewImage.build(signature, view, 3, emptyMap())!!

    @Test
    fun `asking whether an image is kept does not count as a use`() {
        val one = image("a")
        val store = PreviewStore(maxBytes = 2 * one.bytes)
        store.put(one)
        store.put(image("b"))
        assertTrue(store.has("a", view))
        store.put(image("c"))
        assertFalse(store.has("a", view), "a was the least recently used, has() or not")
        assertNotNull(store.get("b", view))
        store.put(image("d"))
        assertNotNull(store.get("b", view), "get() counts: c went instead")
        assertNull(store.get("c", view))
        assertEquals(2 * one.bytes, store.size)
    }

    @Test
    fun `an image for a view the map has left is not answered`() {
        val store = PreviewStore()
        store.put(image("a"))
        assertFalse(store.has("a", view.copy(zoom = 8.0)))
        assertNull(store.get("a", view.copy(zoom = 8.0)))
    }
}
