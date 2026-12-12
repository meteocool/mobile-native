package com.meteocool.shared.radar

import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

internal actual object PlatformZlib : Zlib {
    actual override fun inflate(data: ByteArray, size: Int): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArray(size)
            var filled = 0
            while (filled < size) {
                val n = inflater.inflate(out, filled, size - filled)
                if (n == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break
                filled += n
            }
            if (filled != size) return null
            // The stream must end here: a longer one is not a stream of [size] bytes. When the output fills up at
            // the last byte, the inflater may not have read the end of the stream yet, so give it one more byte of
            // room. A stream that ends writes nothing into it and reports finished.
            if (!inflater.finished() && (inflater.inflate(ByteArray(1)) != 0 || !inflater.finished())) return null
            return out
        } catch (e: DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
    }

    actual override fun deflate(data: ByteArray, level: Int): ByteArray {
        val deflater = Deflater(level)
        try {
            deflater.setInput(data)
            deflater.finish()
            var out = ByteArray(maxOf(64, data.size / 4))
            var size = 0
            while (!deflater.finished()) {
                if (size == out.size) out = out.copyOf(out.size * 2)
                size += deflater.deflate(out, size, out.size - size)
            }
            return out.copyOf(size)
        } finally {
            deflater.end()
        }
    }
}
