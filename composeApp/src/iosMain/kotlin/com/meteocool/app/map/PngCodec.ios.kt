package com.meteocool.app.map

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.posix.memcpy

/**
 * CoreGraphics only draws into premultiplied bitmaps, so pixels are
 * un-premultiplied after decoding and premultiplied again before encoding.
 * Radar tiles are opaque or fully transparent almost everywhere, so the
 * rounding this costs at the soft edges does not show.
 */
@OptIn(ExperimentalForeignApi::class)
actual object PngCodec {
    private val alphaInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value

    actual fun decode(bytes: ByteArray): Pixels? {
        if (bytes.isEmpty()) return null
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        val cgImage = UIImage(data = data).CGImage ?: return null
        val width = CGImageGetWidth(cgImage).toInt()
        val height = CGImageGetHeight(cgImage).toInt()
        val rgba = ByteArray(width * height * 4)
        val space = CGColorSpaceCreateDeviceRGB()
        rgba.usePinned { pinned ->
            val context = CGBitmapContextCreate(
                pinned.addressOf(0), width.toULong(), height.toULong(), 8u, (width * 4).toULong(), space, alphaInfo,
            )
            CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), cgImage)
            CGContextRelease(context)
        }
        CGColorSpaceRelease(space)
        val pixels = IntArray(width * height) { i ->
            val a = rgba[i * 4 + 3].toInt() and 0xFF
            if (a == 0) {
                0
            } else {
                val r = unpremultiply(rgba[i * 4].toInt() and 0xFF, a)
                val g = unpremultiply(rgba[i * 4 + 1].toInt() and 0xFF, a)
                val b = unpremultiply(rgba[i * 4 + 2].toInt() and 0xFF, a)
                (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Pixels(width, height, pixels)
    }

    actual fun encode(image: Pixels): ByteArray {
        val rgba = ByteArray(image.width * image.height * 4)
        for (i in image.pixels.indices) {
            val p = image.pixels[i]
            val a = p ushr 24
            rgba[i * 4] = premultiply((p shr 16) and 0xFF, a).toByte()
            rgba[i * 4 + 1] = premultiply((p shr 8) and 0xFF, a).toByte()
            rgba[i * 4 + 2] = premultiply(p and 0xFF, a).toByte()
            rgba[i * 4 + 3] = a.toByte()
        }
        val space = CGColorSpaceCreateDeviceRGB()
        val cgImage = rgba.usePinned { pinned ->
            val context = CGBitmapContextCreate(
                pinned.addressOf(0), image.width.toULong(), image.height.toULong(), 8u,
                (image.width * 4).toULong(), space, alphaInfo,
            )
            CGBitmapContextCreateImage(context).also { CGContextRelease(context) }
        }
        CGColorSpaceRelease(space)
        val png = UIImagePNGRepresentation(UIImage(cGImage = cgImage)) ?: return ByteArray(0)
        CGImageRelease(cgImage)
        val out = ByteArray(png.length.toInt())
        if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), png.bytes, png.length) }
        return out
    }

    private fun unpremultiply(c: Int, a: Int) = if (a == 255) c else (c * 255 + a / 2) / a
    private fun premultiply(c: Int, a: Int) = if (a == 255) c else (c * a + 127) / 255
}
