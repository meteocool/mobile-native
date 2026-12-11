package com.meteocool.app.map.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_back_to_live
import com.meteocool.app.resources.sheet_live
import com.meteocool.app.resources.sheet_pause
import com.meteocool.app.resources.sheet_play
import com.meteocool.app.resources.sheet_scrub
import com.meteocool.shared.radar.RadarFrames
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Play and pause the timeline; the map's crossfade does the rest. */
@Composable
internal fun PlayButton(playing: Boolean, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (playing) Res.string.sheet_pause else Res.string.sheet_play)
    FilledIconButton(onClick = onToggle, enabled = enabled, modifier = modifier.semantics { contentDescription = label }) {
        Text(if (playing) "❚❚" else "▶")
    }
}

/**
 * "Live" while the map follows the newest observation; otherwise the shown
 * step relative to it ("+15 min"), and a tap goes back to live.
 */
@Composable
internal fun LivePill(
    live: Boolean,
    offsetMinutes: Int?,
    onBackToLive: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the pill says instead of the offset, as the archive's clock time. */
    label: String? = null,
) {
    val colours = MaterialTheme.colorScheme
    val back = stringResource(Res.string.sheet_back_to_live)
    Surface(
        onClick = onBackToLive,
        enabled = !live,
        shape = CircleShape,
        color = if (live) colours.primaryContainer else colours.secondaryContainer,
        modifier = if (live) modifier else modifier.semantics { contentDescription = back },
    ) {
        val text = label ?: if (live || offsetMinutes == null) stringResource(Res.string.sheet_live) else SheetTexts.offset(offsetMinutes)
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The scrubber over the timeline's frames, for when there is no chart to scrub on. */
@Composable
internal fun FrameSlider(
    frames: RadarFrames,
    shownStep: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    /** Told when a finger goes down on the slider (true) and when it lifts (false). */
    onScrub: (Boolean) -> Unit = {},
) {
    val scrub by rememberUpdatedState(onScrub)
    // A slider that leaves while a finger is down gets no release.
    DisposableEffect(Unit) { onDispose { scrub(false) } }
    val list = frames.frames
    val index = list.indexOfFirst { it.step == shownStep }.coerceAtLeast(0)
    val label = stringResource(Res.string.sheet_scrub)
    Slider(
        value = index.toFloat(),
        onValueChange = {
            scrub(true)
            onSelect(list.getOrNull(it.roundToInt())?.step)
        },
        onValueChangeFinished = { scrub(false) },
        valueRange = 0f..(list.size - 1).coerceAtLeast(1).toFloat(),
        enabled = list.size > 1,
        // Spans the screen's width like the chart: a drag from either edge must not become back.
        modifier = modifier.keepSystemGesturesOff().semantics { contentDescription = label },
    )
}
