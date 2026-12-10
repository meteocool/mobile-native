package com.meteocool.app.map.sheet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.meteocool.app.map.RADAR_PALETTE
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_legend_dbz
import com.meteocool.app.resources.sheet_reflectivity_note
import com.meteocool.shared.forecast.ForecastChart
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The colour scale of the map's radar, from [ForecastChart.LEGEND_FROM_DBZ]
 * to the palette's end. When the map shows a column product, which the chart
 * does not, a note says the chart stays in reflectivity instead.
 */
@Composable
internal fun SheetLegend(mapShowsReflectivity: Boolean, modifier: Modifier = Modifier) {
    val from = ForecastChart.LEGEND_FROM_DBZ
    val to = remember { ForecastChart.legendToDbz(RADAR_PALETTE) }
    val colours = remember(from, to) {
        List(64) { i -> ForecastChart.barColour(from + (to - from) * i / 63, RADAR_PALETTE, forecast = false) }
    }
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) {
            val w = size.width / colours.size
            colours.forEachIndexed { i, c ->
                drawRect(c?.let(::Color) ?: Color.Transparent, Offset(i * w, 0f), Size(w + 1f, size.height))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.labelSmall
            val colour = MaterialTheme.colorScheme.onSurfaceVariant
            Text(stringResource(Res.string.sheet_legend_dbz, from.roundToInt()), style = style, color = colour)
            Text(stringResource(Res.string.sheet_legend_dbz, to.roundToInt()), style = style, color = colour)
        }
        if (!mapShowsReflectivity) {
            Text(
                stringResource(Res.string.sheet_reflectivity_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
