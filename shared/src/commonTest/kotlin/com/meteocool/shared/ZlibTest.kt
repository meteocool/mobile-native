package com.meteocool.shared

import com.meteocool.shared.radar.PlatformZlib as Zlib
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class ZlibTest {
    private val data = ByteArray(5000) { (it % 7 + it / 1000).toByte() }

    @Test
    fun inflateReturnsWhatDeflateWasGiven() {
        for (level in listOf(1, 6, 9)) {
            assertContentEquals(data, Zlib.inflate(Zlib.deflate(data, level), data.size), "level $level")
        }
    }

    @Test
    fun anEmptyInputRoundTrips() {
        assertContentEquals(ByteArray(0), Zlib.inflate(Zlib.deflate(ByteArray(0), 6), 0))
    }

    @Test
    fun inflateIsNullWhenTheStreamIsNotOfTheSizeAsked() {
        val packed = Zlib.deflate(data, 6)

        assertNull(Zlib.inflate(packed, data.size + 1))
    }

    @Test
    fun inflateIsNullForBytesThatAreNoZlibStream() {
        assertNull(Zlib.inflate(ByteArray(16) { 0x55 }, 16))
    }
}
