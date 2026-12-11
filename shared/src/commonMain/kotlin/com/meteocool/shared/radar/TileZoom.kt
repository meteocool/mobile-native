package com.meteocool.shared.radar

import kotlin.math.floor

/**
 * The zoom of the tiles MapLibre asks for at [cameraZoom]: the camera zoom rounded to the nearest whole one, half up.
 * Our raster sources have 512 px tiles, so there is no offset to add.
 */
fun tileZoomOf(cameraZoom: Double): Int = floor(cameraZoom + 0.5).toInt()
