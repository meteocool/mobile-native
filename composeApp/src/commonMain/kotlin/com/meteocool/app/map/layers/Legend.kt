package com.meteocool.app.map.layers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.meteocool.app.resources.map_age_hours
import com.meteocool.app.resources.map_age_now
import com.meteocool.app.resources.map_lightning_scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_legend_dbz
import com.meteocool.app.resources.map_legend_drizzle
import com.meteocool.app.resources.map_legend_pictograms
import com.meteocool.app.resources.map_legend_hail
import com.meteocool.app.resources.map_legend_heavy_rain
import com.meteocool.app.resources.map_legend_lightning
import com.meteocool.app.resources.map_legend_mesocyclone
import com.meteocool.app.resources.map_legend_rain
import com.meteocool.app.resources.map_legend_storm
import com.meteocool.app.resources.map_legend_storm_hail
import com.meteocool.shared.radar.ColumnScale
import com.meteocool.shared.radar.ColumnScales
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarProductInfo
import com.meteocool.shared.radar.RadarProducts
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The colour scale of [product] and the pictograms of the map's overlays.
 * The reflectivity scale is labelled in words, or in dBZ when [pictograms] is
 * off; [onTogglePictograms] switches between them, as Android's legend does.
 */
@Composable
fun Legend(
    product: RadarProductInfo,
    palette: String,
    modifier: Modifier = Modifier,
    pictograms: Boolean = true,
    onTogglePictograms: (() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val scale = ColumnScales.of(product.kind)
        if (scale == null) ReflectivityScale(palette, pictograms) else ColumnScaleBar(scale)
        if (scale == null && onTogglePictograms != null) {
            TextButton(onClick = onTogglePictograms, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(stringResource(if (pictograms) Res.string.map_legend_dbz else Res.string.map_legend_pictograms))
            }
        }
        Pictogram(Res.string.map_legend_storm) { StormDot(Color(0xFF2F9E44), hail = false) }
        Pictogram(Res.string.map_legend_storm_hail) { StormDot(Color(0xFFF0B429), hail = true) }
        Pictogram(Res.string.map_legend_mesocyclone) { Ring() }
        Pictogram(Res.string.map_legend_lightning) {
            Row {
                listOf(0xFFFFFFFF, 0xFFFF922B, 0xFF862E9C).forEach {
                    Text("+", color = Color(it), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.width(8.dp))
                }
            }
        }
    }
}

/** Reflectivity from 5 to 70 dBZ in the radar palette, named as on Android or in dBZ. */
@Composable
private fun ReflectivityScale(palette: String, words: Boolean) {
    val table = RadarLut.forPalette(RadarProducts.palette(RadarProducts.DEFAULT, palette))
    val from = RadarLut.byteOf(5.0)
    val to = RadarLut.byteOf(70.0)
    Column {
        Bar((from..to).map { table[it] })
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            if (words) {
                listOf(Res.string.map_legend_drizzle, Res.string.map_legend_rain, Res.string.map_legend_heavy_rain, Res.string.map_legend_hail)
                    .forEach { Text(stringResource(it), style = MaterialTheme.typography.labelSmall) }
            } else {
                DBZ_TICKS.forEach { Text(if (it == DBZ_TICKS.last()) "$it dBZ" else "$it", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

/** A column product's fixed scale with its ticks, "0 km" ... "16 km". */
@Composable
private fun ColumnScaleBar(scale: ColumnScale) {
    val first = scale.stops.first().value
    val last = scale.stops.last().value
    Column {
        Bar((0..100).map { scale.colourOf(first + (last - first) * it / 100.0) })
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            scale.ticks.forEach { tick ->
                val n = if (tick % 1.0 == 0.0) tick.toLong().toString() else tick.toString()
                Text("$n ${scale.unit}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun Bar(colours: List<Int>) {
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val w = size.width / colours.size
        colours.forEachIndexed { i, argb ->
            drawRect(Color(argb), topLeft = Offset(i * w, 0f), size = Size(w + 1f, size.height))
        }
    }
}

@Composable
private fun Pictogram(label: StringResource, symbol: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { symbol() }
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun StormDot(colour: Color, hail: Boolean) {
    Canvas(Modifier.size(20.dp)) {
        drawCircle(colour)
        drawCircle(if (hail) Color(0xFFE03131) else Color.White, style = Stroke(width = if (hail) 3.dp.toPx() else 1.5.dp.toPx()))
    }
}

@Composable
private fun Ring() {
    Canvas(Modifier.size(22.dp)) { drawCircle(Color(0xFFE03131), style = Stroke(width = 2.5.dp.toPx())) }
}

/**
 * How old a strike is by its colour, as core's lightning scale line: white
 * now, through yellow, orange and red to purple at two hours.
 */
@Composable
fun LightningScale(modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(Res.string.map_lightning_scale), style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(14.dp).padding(top = 4.dp)) {
            drawRect(Brush.horizontalGradient(*STRIKE_STOPS.map { (at, argb) -> at to Color(argb) }.toTypedArray()))
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.map_age_now), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(Res.string.map_age_hours, 1), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(Res.string.map_age_hours, 2), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** The strike colours of the map's lightning layers, by age as a share of two hours. */
private val STRIKE_STOPS = listOf(
    0f to 0xFFFFFFFF,
    300f / 7200 to 0xFFFFE066,
    1200f / 7200 to 0xFFFF922B,
    3600f / 7200 to 0xFFE03131,
    1f to 0xFF862E9C,
)

/** The reflectivity ticks shown in place of the words, in dBZ. */
private val DBZ_TICKS = listOf(5, 20, 35, 50, 70)
