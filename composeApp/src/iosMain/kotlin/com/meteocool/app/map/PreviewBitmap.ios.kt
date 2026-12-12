package com.meteocool.app.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun previewBitmap(argb: IntArray, width: Int, height: Int): ImageBitmap {
    // Skia's BGRA_8888 is the bytes B, G, R, A of each pixel.
    val bytes = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val c = argb[i]
        bytes[4 * i] = c.toByte()
        bytes[4 * i + 1] = (c ushr 8).toByte()
        bytes[4 * i + 2] = (c ushr 16).toByte()
        bytes[4 * i + 3] = (c ushr 24).toByte()
    }
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    val bitmap = Bitmap()
    bitmap.allocPixels(info)
    bitmap.installPixels(info, bytes, width * 4)
    return bitmap.asComposeImageBitmap()
}
