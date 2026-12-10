package com.meteocool.shared.forecast

import com.meteocool.shared.radar.RadarColormaps
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.timeline.RadarProduct
import kotlin.math.roundToInt

/**
 * The maths of the forecast sheet's rain chart: the colour and height of a
 * bar, which bar a touch is on, and the range of the legend under it.
 *
 * A bar takes the colour the radar on the map gives its reflectivity, from
 * the same [RadarLut] table, so chart and map agree. The map's tiles fade the
 * palette's low end in; the chart draws every bar opaque, and the nowcast's at
 * [FORECAST_ALPHA], as core's timeline does.
 */
object ForecastChart {
    /** core's opacity for a forecast step. */
    const val FORECAST_ALPHA = 0.72f

    /** The reflectivity of a full-height bar. */
    const val FULL_BAR_DBZ = 55.0

    /** Where the legend strip starts, as core's `RadarScaleLine`: below it every palette only fades in. */
    const val LEGEND_FROM_DBZ = 5.0

    /** 0xAARRGGBB of the bar for [dbz] in [palette], or null for no bar: dry, missing or non-finite. */
    fun barColour(dbz: Double?, palette: String, forecast: Boolean): Int? {
        if (dbz == null || !dbz.isFinite() || dbz <= 0.0) return null
        val colour = RadarLut.forPalette(palette)[RadarLut.byteOf(dbz)]
        if (colour == 0) return null
        val alpha = if (forecast) (FORECAST_ALPHA * 255).roundToInt() else 255
        return (alpha shl 24) or (colour and 0xFFFFFF)
    }

    /** A bar's height as a share of the chart, 0 to 1. */
    fun barHeight(dbz: Double?): Float {
        if (dbz == null || !dbz.isFinite()) return 0f
        return (dbz / FULL_BAR_DBZ).coerceIn(0.0, 1.0).toFloat()
    }

    /** The bar under [x] on a chart [width] wide with [count] bars, the ends included. */
    fun barAt(x: Float, width: Float, count: Int): Int {
        if (count <= 0 || width <= 0f) return 0
        return (x / width * count).toInt().coerceIn(0, count - 1)
    }

    /** The dBZ of [palette]'s last entry, where the legend strip ends. Unknown palettes are Classic. */
    fun legendToDbz(palette: String): Double {
        val (leftPad, rgba) = RadarColormaps.tables[palette] ?: RadarColormaps.tables.getValue("classic")
        return RadarLut.dbzOf(leftPad + rgba.size - 1)
    }

    /**
     * Whether the map's [product] is a reflectivity, which the chart's dBZ and
     * legend describe. Echo tops and VIL are column quantities in other units;
     * the chart stays in dBZ for them, as the nowcast is reflectivity whatever
     * the map shows.
     */
    fun mapShowsReflectivity(product: RadarProduct): Boolean =
        !product.id.startsWith("echotop") && product.id != "vil"
}
