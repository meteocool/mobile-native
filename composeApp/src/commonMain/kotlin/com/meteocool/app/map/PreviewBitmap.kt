package com.meteocool.app.map

import androidx.compose.ui.graphics.ImageBitmap

/**
 * A bitmap of [width] x [height] pixels from [argb], row by row, alpha not premultiplied: how a preview image
 * ([com.meteocool.shared.radar.PreviewImage]) is handed to the map. Compose has no common way to write pixels into a
 * bitmap, so each platform makes it its own way.
 */
internal expect fun previewBitmap(argb: IntArray, width: Int, height: Int): ImageBitmap
