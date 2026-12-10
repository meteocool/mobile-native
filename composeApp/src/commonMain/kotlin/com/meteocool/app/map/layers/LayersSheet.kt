package com.meteocool.app.map.layers

import com.meteocool.app.map.MapKind
import com.meteocool.app.resources.map_kind
import com.meteocool.app.resources.map_kind_radar
import com.meteocool.app.resources.map_kind_lightning
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meteocool.app.map.BaseMap
import com.meteocool.app.map.MapSettings
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_base_cyclosm
import com.meteocool.app.resources.map_base_map
import com.meteocool.app.resources.map_base_dark
import com.meteocool.app.resources.map_base_light
import com.meteocool.app.resources.map_base_meteocool
import com.meteocool.app.resources.map_location
import com.meteocool.app.resources.map_zoom_on_start
import com.meteocool.app.resources.map_base_osm
import com.meteocool.app.resources.map_legend
import com.meteocool.app.resources.map_overlay_lightning
import com.meteocool.app.resources.map_overlay_mesocyclones
import com.meteocool.app.resources.map_overlay_motion
import com.meteocool.app.resources.map_overlay_stations
import com.meteocool.app.resources.map_overlay_storms
import com.meteocool.app.resources.map_overlays
import com.meteocool.app.resources.map_product_cappi2km
import com.meteocool.app.resources.map_product_cappi3km
import com.meteocool.app.resources.map_product_cappi5km
import com.meteocool.app.resources.map_product_cappi8km
import com.meteocool.app.resources.map_product_colmax
import com.meteocool.app.resources.map_product_dmax
import com.meteocool.app.resources.map_product_echotop18
import com.meteocool.app.resources.map_product_echotop45
import com.meteocool.app.resources.map_product_echotop50
import com.meteocool.app.resources.map_product_hx
import com.meteocool.app.resources.map_product_merged
import com.meteocool.app.resources.map_product_title
import com.meteocool.app.resources.map_product_vil
import com.meteocool.app.resources.map_station_gusts
import com.meteocool.app.resources.map_station_humidity
import com.meteocool.app.resources.map_station_parameter_title
import com.meteocool.app.resources.map_station_precipitation
import com.meteocool.app.resources.map_station_pressure
import com.meteocool.app.resources.map_station_temperature
import com.meteocool.app.resources.map_station_wind
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.stations.StationParameter
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The layers button's sheet, as on Android: the radar product in its groups,
 * the base map, the overlays with the station value, and the legend.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LayersSheet(settings: AppSettings, onSelectProduct: (String) -> Unit, onDismiss: () -> Unit) {
    val product by settings.observe(MapSettings.PRODUCT).collectAsState()
    val baseMap by settings.observe(MapSettings.BASE_MAP).collectAsState()
    val stations by settings.observe(MapSettings.STATIONS).collectAsState()
    val parameter by settings.observe(MapSettings.STATION_PARAMETER).collectAsState()
    val palette by settings.observe(MapSettings.RADAR_PALETTE).collectAsState()
    val current = RadarProducts.of(product)
    val kind by settings.observe(MapSettings.MAP_KIND).collectAsState()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Heading(Res.string.map_kind)
            Choice(stringResource(Res.string.map_kind_radar), selected = kind == MapKind.RADAR) { settings[MapSettings.MAP_KIND] = MapKind.RADAR }
            Choice(stringResource(Res.string.map_kind_lightning), selected = kind == MapKind.LIGHTNING) { settings[MapSettings.MAP_KIND] = MapKind.LIGHTNING }
            if (kind == MapKind.LIGHTNING) LightningScale(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

            Heading(Res.string.map_product_title)
            RadarProducts.ALL.forEachIndexed { i, info ->
                if (i > 0 && RadarProducts.ALL[i - 1].group != info.group) HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Choice(stringResource(productName(info.id)), selected = info.id == current.id) { onSelectProduct(info.id) }
            }

            Heading(Res.string.map_base_map)
            BaseMap.entries.forEach { map ->
                Choice(stringResource(baseMapName(map)), selected = map == baseMap) { settings[MapSettings.BASE_MAP] = map }
            }

            Heading(Res.string.map_overlays)
            Toggle(Res.string.map_overlay_storms, MapSettings.STORMS, settings)
            Toggle(Res.string.map_overlay_mesocyclones, MapSettings.MESOCYCLONES, settings)
            Toggle(Res.string.map_overlay_lightning, MapSettings.LIGHTNING, settings)
            Toggle(Res.string.map_overlay_motion, MapSettings.MOTION, settings)
            Toggle(Res.string.map_overlay_stations, MapSettings.STATIONS, settings)
            if (stations) {
                Text(
                    stringResource(Res.string.map_station_parameter_title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StationParameter.entries.forEach { p ->
                        FilterChip(
                            selected = p == StationParameter.of(parameter),
                            onClick = { settings[MapSettings.STATION_PARAMETER] = p.id },
                            label = { Text(stringResource(stationName(p))) },
                        )
                    }
                }
            }

            Heading(Res.string.map_location)
            Toggle(Res.string.map_zoom_on_start, MapSettings.ZOOM_ON_START, settings)

            Heading(Res.string.map_legend)
            val pictograms by settings.observe(MapSettings.LEGEND_PICTOGRAMS).collectAsState()
            Legend(
                current,
                palette,
                Modifier.padding(horizontal = 16.dp),
                pictograms = pictograms,
                onTogglePictograms = { settings[MapSettings.LEGEND_PICTOGRAMS] = !pictograms },
            )
        }
    }
}

@Composable
private fun Heading(text: StringResource) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Toggle(label: StringResource, key: SettingKey<Boolean>, settings: AppSettings) {
    val on by settings.observe(key).collectAsState()
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = on, role = Role.Switch, onValueChange = { settings[key] = it })
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

/** The menu name of the radar product [id]. */
fun productName(id: String): StringResource = when (id) {
    "merged" -> Res.string.map_product_merged
    "dmax" -> Res.string.map_product_dmax
    "colmax" -> Res.string.map_product_colmax
    "echotop18" -> Res.string.map_product_echotop18
    "echotop45" -> Res.string.map_product_echotop45
    "echotop50" -> Res.string.map_product_echotop50
    "vil" -> Res.string.map_product_vil
    "cappi2km" -> Res.string.map_product_cappi2km
    "cappi3km" -> Res.string.map_product_cappi3km
    "cappi5km" -> Res.string.map_product_cappi5km
    "cappi8km" -> Res.string.map_product_cappi8km
    else -> Res.string.map_product_hx
}

private fun baseMapName(map: BaseMap): StringResource = when (map) {
    BaseMap.METEOCOOL -> Res.string.map_base_meteocool
    BaseMap.LIGHT -> Res.string.map_base_light
    BaseMap.DARK -> Res.string.map_base_dark
    BaseMap.OSM -> Res.string.map_base_osm
    BaseMap.CYCLOSM -> Res.string.map_base_cyclosm
}

private fun stationName(p: StationParameter): StringResource = when (p) {
    StationParameter.WIND -> Res.string.map_station_wind
    StationParameter.GUSTS -> Res.string.map_station_gusts
    StationParameter.TEMPERATURE -> Res.string.map_station_temperature
    StationParameter.PRECIPITATION -> Res.string.map_station_precipitation
    StationParameter.HUMIDITY -> Res.string.map_station_humidity
    StationParameter.PRESSURE -> Res.string.map_station_pressure
}
