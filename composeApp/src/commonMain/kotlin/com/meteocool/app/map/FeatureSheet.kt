package com.meteocool.app.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meteocool.app.alerts.formatDateTime
import com.meteocool.app.map.layers.ageText
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_detail_hail
import com.meteocool.app.resources.map_detail_lightning
import com.meteocool.app.resources.map_detail_motion
import com.meteocool.app.resources.map_detail_peak
import com.meteocool.app.resources.map_detail_seen
import com.meteocool.app.resources.map_detail_severity
import com.meteocool.app.resources.map_detail_station
import com.meteocool.app.resources.map_detail_storm
import com.meteocool.shared.map.FeatureDetail
import com.meteocool.shared.radar.RadarClock
import org.jetbrains.compose.resources.stringResource

/**
 * What a tap on a storm cell, a station or a lightning strike tells about it,
 * as Android's map does through the web page's popups. The web page's 3D view
 * and drawers are not part of it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeatureSheet(detail: FeatureDetail, now: Long, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (detail) {
                is FeatureDetail.Storm -> {
                    Title(stringResource(Res.string.map_detail_storm))
                    Line(stringResource(Res.string.map_detail_severity, detail.severity))
                    if (detail.hail) Line(stringResource(Res.string.map_detail_hail))
                    detail.peakDbz?.let { Line(stringResource(Res.string.map_detail_peak, it)) }
                    val heading = detail.headingDeg
                    val speed = detail.speedKmh
                    if (heading != null && speed != null) Line(stringResource(Res.string.map_detail_motion, heading, speed))
                    detail.lastSeen?.let { Line(stringResource(Res.string.map_detail_seen, seen(it, now))) }
                }
                is FeatureDetail.Station -> {
                    Title(detail.name ?: stringResource(Res.string.map_detail_station))
                    Text(detail.value, style = MaterialTheme.typography.headlineSmall)
                }
                is FeatureDetail.Lightning -> {
                    Title(stringResource(Res.string.map_detail_lightning))
                    Line(seen(detail.time, now))
                }
            }
        }
    }
}

/** "14:05 · 3 min ago". */
@Composable
private fun seen(time: Long, now: Long): String = "${formatDateTime(time)} · ${ageText(RadarClock.age(time, now))}"

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleLarge)

@Composable
private fun Line(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)
