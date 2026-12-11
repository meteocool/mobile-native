package com.meteocool.shared.radar

/**
 * The platform's zlib, for the compressed stream in a PNG's IDAT chunks.
 *
 * Both platforms ship zlib as a system library (`java.util.zip` on Android, `libz` on iOS), so this adds no
 * dependency and runs at native speed; a deflate written in common Kotlin would be slower and more code to keep.
 */
internal expect object Zlib {
    /** [data] inflated, when it is a zlib stream of exactly [size] bytes; null otherwise. */
    fun inflate(data: ByteArray, size: Int): ByteArray?

    /** [data] as a zlib stream, compressed at [level] (1, fastest, to 9, smallest). */
    fun deflate(data: ByteArray, level: Int): ByteArray
}
