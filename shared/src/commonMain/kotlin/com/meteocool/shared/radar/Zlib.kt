package com.meteocool.shared.radar

/**
 * zlib, for the compressed stream in a PNG's IDAT chunks. [ValuePng] takes it as a parameter, so common tests can
 * hand it a fake ([PlatformZlib] is the real one).
 */
internal interface Zlib {
    /** [data] inflated, when it is a zlib stream of exactly [size] bytes; null otherwise. */
    fun inflate(data: ByteArray, size: Int): ByteArray?

    /** [data] as a zlib stream, compressed at [level] (1, fastest, to 9, smallest). */
    fun deflate(data: ByteArray, level: Int): ByteArray
}

/**
 * The platform's zlib. Both platforms ship it as a system library (`java.util.zip` on Android, `libz` on iOS), so
 * this adds no dependency and runs at native speed; a deflate written in common Kotlin would be slower and more
 * code to keep. These two actuals are the only platform code on the radar tile path.
 */
internal expect object PlatformZlib : Zlib {
    override fun inflate(data: ByteArray, size: Int): ByteArray?

    override fun deflate(data: ByteArray, level: Int): ByteArray
}
