package com.meteocool.shared

import com.meteocool.shared.radar.PlatformZlib
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class ZlibTest {
    private val data = ByteArray(5000) { (it % 7 + it / 1000).toByte() }

    @Test
    fun inflateReturnsWhatDeflateWasGiven() {
        for (level in listOf(1, 6, 9)) {
            assertContentEquals(data, PlatformZlib.inflate(PlatformZlib.deflate(data, level), data.size), "level $level")
        }
    }

    @Test
    fun anEmptyInputRoundTrips() {
        assertContentEquals(ByteArray(0), PlatformZlib.inflate(PlatformZlib.deflate(ByteArray(0), 6), 0))
    }

    @Test
    fun inflateIsNullWhenTheStreamIsNotOfTheSizeAsked() {
        val packed = PlatformZlib.deflate(data, 6)

        assertNull(PlatformZlib.inflate(packed, data.size + 1))
    }

    @Test
    fun inflateIsNullWhenTheStreamHoldsMoreThanTheSizeAsked() {
        val packed = PlatformZlib.deflate(data, 6)

        assertNull(PlatformZlib.inflate(packed, data.size - 1))
    }

    @Test
    fun inflateIsNullForGarbageAskedForNoBytes() {
        assertNull(PlatformZlib.inflate(ByteArray(16) { 0x55 }, 0))
    }

    @Test
    fun inflateIsNullForAStreamOfSomeBytesAskedForNone() {
        assertNull(PlatformZlib.inflate(PlatformZlib.deflate(data, 6), 0))
    }

    @Test
    fun inflateIsNullForBytesThatAreNoZlibStream() {
        assertNull(PlatformZlib.inflate(ByteArray(16) { 0x55 }, 16))
    }
}
