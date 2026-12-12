package com.meteocool.shared.radar

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.zlib.Z_OK
import platform.zlib.compress2
import platform.zlib.compressBound
import platform.zlib.uLongfVar
import platform.zlib.uncompress

@OptIn(ExperimentalForeignApi::class)
internal actual object PlatformZlib : Zlib {
    actual override fun inflate(data: ByteArray, size: Int): ByteArray? {
        if (data.isEmpty() || size < 0) return null
        // A Kotlin array of length 0 has no address to pin, so an empty result is inflated into one scratch byte.
        // `uncompress` returns Z_OK only when the stream ended, so a length of 0 means a valid, empty stream.
        val out = ByteArray(maxOf(size, 1))
        val ok = memScoped {
            val length = alloc<uLongfVar>()
            length.value = out.size.convert()
            val result = data.usePinned { source ->
                out.usePinned { target ->
                    uncompress(
                        target.addressOf(0).reinterpret<UByteVar>(),
                        length.ptr,
                        source.addressOf(0).reinterpret<UByteVar>(),
                        data.size.convert(),
                    )
                }
            }
            result == Z_OK && length.value.toInt() == size
        }
        return (if (size == 0) ByteArray(0) else out).takeIf { ok }
    }

    actual override fun deflate(data: ByteArray, level: Int): ByteArray {
        val out = ByteArray(compressBound(data.size.convert()).toInt())
        val written = memScoped {
            val length = alloc<uLongfVar>()
            length.value = out.size.convert()
            val result = data.usePinned { source ->
                out.usePinned { target ->
                    compress2(
                        target.addressOf(0).reinterpret<UByteVar>(),
                        length.ptr,
                        if (data.isEmpty()) null else source.addressOf(0).reinterpret<UByteVar>(),
                        data.size.convert(),
                        level,
                    )
                }
            }
            check(result == Z_OK) { "zlib compress2 failed: $result" }
            length.value.toInt()
        }
        return out.copyOf(written)
    }
}
