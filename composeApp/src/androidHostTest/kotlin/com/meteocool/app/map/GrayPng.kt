package com.meteocool.app.map

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** An 8-bit gray PNG of [size] square whose pixel values are [value] of their index, as the server's value tiles. */
internal fun grayPng(size: Int, value: (Int) -> Int): ByteArray {
    val rows = ByteArray((size + 1) * size)
    for (row in 0 until size) for (column in 0 until size) rows[row * (size + 1) + 1 + column] = value(row * size + column).toByte()
    val deflater = Deflater().apply { setInput(rows); finish() }
    val idat = ByteArrayOutputStream().apply {
        val buffer = ByteArray(4096)
        while (!deflater.finished()) write(buffer, 0, deflater.deflate(buffer))
    }.toByteArray()
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
    fun int(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    fun chunk(type: String, data: ByteArray) {
        out.write(int(data.size))
        val typed = type.toByteArray() + data
        out.write(typed)
        out.write(int(CRC32().apply { update(typed) }.value.toInt()))
    }
    chunk("IHDR", int(size) + int(size) + byteArrayOf(8, 0, 0, 0, 0))
    chunk("IDAT", idat)
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}
