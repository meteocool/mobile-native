package com.meteocool.app.map

/** A decoded image: [pixels] are 0xAARRGGBB, not premultiplied, row by row. */
class Pixels(val width: Int, val height: Int, val pixels: IntArray)

/** PNG decoding and encoding with each platform's own image library. */
expect object PngCodec {
    fun decode(bytes: ByteArray): Pixels?
    fun encode(image: Pixels): ByteArray
}
