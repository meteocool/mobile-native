package com.meteocool.app.map.sheet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_chart
import com.meteocool.shared.forecast.ForecastChart
import com.meteocool.shared.forecast.ForecastSummary
import com.meteocool.shared.radar.RadarFrames
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The rain at the reader's place as bars, one per frame, in the map's radar
 * colours: the observed look-back opaque, the nowcast fainter. It is also the
 * scrubber: a tap or a horizontal drag selects the radar frame nearest the
 * finger, so the map always has something to draw. Bars past the radar frames
 * (the point forecast can reach further than the map's nowcast) are drawn
 * dimmed and select the nearest frame instead. The needle marks the frame the
 * map shows; while live it is a knob, otherwise a pill with the clock time.
 */
@Composable
internal fun RainChart(
    summary: ForecastSummary,
    /** The frames the map can draw, which every selection snaps to. */
    frames: RadarFrames,
    /** The step the map shows, or null with no frames yet. */
    shownStep: Long?,
    live: Boolean,
    /** The radar colour map, the same as the map's. */
    palette: String,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** Told when a finger goes down to drag the needle (true) and when it lifts (false). */
    onScrub: (Boolean) -> Unit = {},
) {
    val bars = summary.bars
    val select by rememberUpdatedState { time: Long -> frames.snap(time)?.let(onSelect) }
    val scrub by rememberUpdatedState(onScrub)
    // A chart that leaves while a finger is down (the sheet collapses) gets no release.
    DisposableEffect(Unit) { onDispose { scrub(false) } }
    val colours = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val pillStyle = MaterialTheme.typography.labelSmall.copy(color = colours.onPrimary)
    val shownBar = shownStep?.let(summary::barOf)
    val pillText = shownStep?.takeUnless { live }?.let(::clockTime)
    val chartLabel = stringResource(Res.string.sheet_chart)
    val labelTexts = summary.labels.map { SheetTexts.offset(it.minutes) }

    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .keepSystemGesturesOff()
                .pointerInput(bars, frames) {
                    detectTapGestures { select(bars[ForecastChart.barAt(it.x, size.width.toFloat(), bars.size)].time) }
                }
                .pointerInput(bars, frames) {
                    // New frames (a refresh, a late network's copy) restart this mid-drag, and a restarted gesture
                    // gets neither end nor cancel: the finally lets go of the needle then too.
                    try {
                        detectHorizontalDragGestures(
                            onDragStart = { scrub(true) },
                            onDragEnd = { scrub(false) },
                            onDragCancel = { scrub(false) },
                        ) { change, _ ->
                            change.consume()
                            select(bars[ForecastChart.barAt(change.position.x, size.width.toFloat(), bars.size)].time)
                        }
                    } finally {
                        scrub(false)
                    }
                }
                .semantics {
                    contentDescription = chartLabel
                    pillText?.let { stateDescription = it }
                    val last = bars.lastIndex.coerceAtLeast(1)
                    progressBarRangeInfo = ProgressBarRangeInfo((shownBar ?: 0).toFloat(), 0f..last.toFloat(), last - 1)
                    setProgress { target ->
                        bars.getOrNull(target.roundToInt())?.let { select(it.time); true } ?: false
                    }
                },
        ) {
            if (bars.isEmpty()) return@Canvas
            val slot = size.width / bars.size
            val gap = (slot * 0.18f).coerceAtMost(3.dp.toPx())
            val minBar = 2.dp.toPx()
            val top = 22.dp.toPx() // room for the needle's pill
            val chartHeight = size.height - top
            bars.forEachIndexed { i, bar ->
                val forecast = i >= summary.firstForecastBar
                val argb = ForecastChart.barColour(bar.dbz, palette, forecast)
                val drawable = frames.covers(bar.time)
                val colour = (argb?.let(::Color) ?: colours.outlineVariant)
                    .let { if (drawable) it else it.copy(alpha = it.alpha * UNDRAWABLE_ALPHA) }
                val h = (ForecastChart.barHeight(bar.dbz) * chartHeight).coerceAtLeast(minBar)
                drawRoundRect(
                    colour,
                    topLeft = Offset(i * slot + gap / 2, size.height - h),
                    size = Size(slot - gap, h),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            // The edge between observation and nowcast.
            val nowX = summary.nowPosition * size.width
            drawLine(
                colours.primary,
                Offset(nowX, top),
                Offset(nowX, size.height),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
            // The needle at the frame the map shows.
            if (shownStep != null) {
                val x = summary.position(shownStep) * size.width
                drawLine(colours.onSurface, Offset(x, top), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                if (pillText == null) {
                    drawCircle(colours.primary, radius = 6.dp.toPx(), center = Offset(x, top))
                    drawCircle(colours.surface, radius = 2.5.dp.toPx(), center = Offset(x, top))
                } else {
                    val text = measurer.measure(pillText, pillStyle)
                    val padX = 6.dp.toPx()
                    val w = text.size.width + 2 * padX
                    val h = text.size.height.toFloat() + 2.dp.toPx()
                    val left = (x - w / 2).coerceIn(0f, size.width - w)
                    drawRoundRect(colours.primary, Offset(left, 0f), Size(w, h), CornerRadius(h / 2))
                    drawText(text, topLeft = Offset(left + padX, 1.dp.toPx()))
                    drawLine(colours.primary, Offset(x, h), Offset(x, top), strokeWidth = 2.dp.toPx())
                }
            }
        }
        // The time axis: a tick label every half hour, centred on its position.
        Layout(
            content = {
                labelTexts.forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = colours.onSurfaceVariant)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
            val height = placeables.maxOfOrNull { it.height } ?: 0
            layout(constraints.maxWidth, height) {
                placeables.forEachIndexed { i, p ->
                    val centre = summary.labels[i].position * constraints.maxWidth
                    p.place((centre - p.width / 2).roundToInt().coerceIn(0, constraints.maxWidth - p.width), 0)
                }
            }
        }
    }
}

/** How much a bar the map has no frame for keeps of its colour. */
private const val UNDRAWABLE_ALPHA = 0.3f
