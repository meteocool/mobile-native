package com.meteocool.shared.radar

import kotlin.math.roundToInt

/** What a product's tile bytes measure, and so how they are coloured. */
enum class ProductKind(
    /** The `values.encoding` the backend serves this kind in. */
    val encoding: String,
) {
    /** Reflectivity in dBZ, `(dBZ + 32.5) * 2`: coloured with the chosen radar palette. */
    REFLECTIVITY(RadarLut.ENCODING),

    /** Echo top height, byte × 250 m. */
    ECHO_TOP("height-250m-u8"),

    /** Vertically integrated liquid, byte × 0.5 kg/m². */
    VIL("vil-0.5kg-u8"),
}

/**
 * One radar product the map can show, in the order and groups of the Android
 * app's product menu (its `RadarProduct`, after core's product list).
 */
data class RadarProductInfo(
    /** The backend's name, as `/v3/radar/timeseries?products=` takes it; `hx` is assembled by the app. */
    val id: String,
    /** The menu's section: lowest scan, column maximum, column products, constant altitude. */
    val group: Int,
    val kind: ProductKind,
)

/** The catalogue of radar products. */
object RadarProducts {
    const val HX = "hx"

    val ALL: List<RadarProductInfo> = listOf(
        RadarProductInfo(HX, 0, ProductKind.REFLECTIVITY),
        RadarProductInfo("merged", 0, ProductKind.REFLECTIVITY),
        RadarProductInfo("dmax", 1, ProductKind.REFLECTIVITY),
        RadarProductInfo("colmax", 1, ProductKind.REFLECTIVITY),
        RadarProductInfo("echotop18", 2, ProductKind.ECHO_TOP),
        RadarProductInfo("echotop45", 2, ProductKind.ECHO_TOP),
        RadarProductInfo("echotop50", 2, ProductKind.ECHO_TOP),
        RadarProductInfo("vil", 2, ProductKind.VIL),
        RadarProductInfo("cappi2km", 3, ProductKind.REFLECTIVITY),
        RadarProductInfo("cappi3km", 3, ProductKind.REFLECTIVITY),
        RadarProductInfo("cappi5km", 3, ProductKind.REFLECTIVITY),
        RadarProductInfo("cappi8km", 3, ProductKind.REFLECTIVITY),
    )

    /** The Android app's default: the national composites. */
    val DEFAULT: RadarProductInfo = ALL.first()

    /** Names the backend no longer serves, and what took their place. */
    private val RETIRED = mapOf("cappi1km" to "cappi2km")

    /** The product named [id] (retired names included), or [DEFAULT] for one the app does not know. */
    fun of(id: String?): RadarProductInfo {
        val name = RETIRED[id] ?: id
        return ALL.firstOrNull { it.id == name } ?: DEFAULT
    }

    /**
     * The palette the map's tile loader colours this product with: the
     * reader's radar [palette] for reflectivity, the fixed column scale otherwise.
     */
    fun palette(product: RadarProductInfo, palette: String): String = when (product.kind) {
        ProductKind.REFLECTIVITY -> palette
        ProductKind.ECHO_TOP -> ColumnScales.ECHO_TOP_PALETTE
        ProductKind.VIL -> ColumnScales.VIL_PALETTE
    }

    /** The palette for a frame's tiles by their [encoding] ([RadarFrame.encoding]), so a frame is always coloured as what it is. */
    fun paletteFor(encoding: String, palette: String): String = when (encoding) {
        ProductKind.ECHO_TOP.encoding -> ColumnScales.ECHO_TOP_PALETTE
        ProductKind.VIL.encoding -> ColumnScales.VIL_PALETTE
        else -> palette
    }
}

/** A colour stop of a column scale: at [value] (in the scale's unit), [rgb] with [alpha]. */
data class ScaleStop(val value: Double, val rgb: Int, val alpha: Int = 255)

/** A column product's colour scale, as core draws it (`lib/columnValues.ts`). */
data class ColumnScale(
    /** The unit a byte counts in: 0.25 km or 0.5 kg/m². */
    val perByte: Double,
    val unit: String,
    val stops: List<ScaleStop>,
    /** The values the legend labels. */
    val ticks: List<Double>,
) {
    /** The colour of [value] as 0xAARRGGBB: linear between stops, clamped at either end. */
    fun colourOf(value: Double): Int {
        val first = stops.first()
        val last = stops.last()
        if (value <= first.value) return argb(first.alpha, first.rgb)
        if (value >= last.value) return argb(last.alpha, last.rgb)
        val upper = stops.indexOfFirst { it.value >= value }
        val a = stops[upper - 1]
        val b = stops[upper]
        val t = (value - a.value) / (b.value - a.value)
        fun mix(shift: Int) = lerp((a.rgb shr shift) and 0xFF, (b.rgb shr shift) and 0xFF, t)
        return argb(lerp(a.alpha, b.alpha, t), (mix(16) shl 16) or (mix(8) shl 8) or mix(0))
    }

    /** The 256 colours by byte; 0 ("nothing") and 255 ("no data") are transparent. */
    fun table(): IntArray = IntArray(256) { byte ->
        if (byte == 0 || byte == 255) 0 else colourOf(byte * perByte)
    }

    private fun lerp(a: Int, b: Int, t: Double) = (a + (b - a) * t).roundToInt().coerceIn(0, 255)

    private fun argb(alpha: Int, rgb: Int) = (alpha shl 24) or (rgb and 0xFFFFFF)
}

/** The fixed scales of the column products, which no radar palette fits. */
object ColumnScales {
    const val ECHO_TOP_PALETTE = "column-echotop"
    const val VIL_PALETTE = "column-vil"

    val ECHO_TOP = ColumnScale(
        perByte = 0.25,
        unit = "km",
        stops = listOf(
            ScaleStop(0.0, 0x414487, 128), ScaleStop(2.0, 0x355f8d), ScaleStop(4.0, 0x2a788e),
            ScaleStop(6.0, 0x21918c), ScaleStop(8.0, 0x22a884), ScaleStop(10.0, 0x44bf70),
            ScaleStop(12.0, 0x7ad151), ScaleStop(14.0, 0xbddf26), ScaleStop(16.0, 0xfde725),
        ),
        ticks = listOf(0.0, 4.0, 8.0, 12.0, 16.0),
    )

    val VIL = ColumnScale(
        perByte = 0.5,
        unit = "kg/m²",
        stops = listOf(
            ScaleStop(0.5, 0x0d0887, 128), ScaleStop(1.0, 0x41049d, 200), ScaleStop(2.0, 0x6a00a8),
            ScaleStop(4.0, 0x8f0da4), ScaleStop(7.0, 0xb12a90), ScaleStop(10.0, 0xcc4778),
            ScaleStop(15.0, 0xe16462), ScaleStop(20.0, 0xf2844b), ScaleStop(30.0, 0xfca636),
            ScaleStop(45.0, 0xfcce25), ScaleStop(70.0, 0xf0f921),
        ),
        ticks = listOf(1.0, 4.0, 10.0, 20.0, 45.0, 70.0),
    )

    private val tables = mapOf(ECHO_TOP_PALETTE to ECHO_TOP.table(), VIL_PALETTE to VIL.table())

    /** The byte table of a column palette, or null for any other name. */
    fun tableOf(palette: String): IntArray? = tables[palette]

    /** The scale of a product kind, or null for reflectivity. */
    fun of(kind: ProductKind): ColumnScale? = when (kind) {
        ProductKind.REFLECTIVITY -> null
        ProductKind.ECHO_TOP -> ECHO_TOP
        ProductKind.VIL -> VIL
    }
}
