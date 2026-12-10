package com.meteocool.app.widget.setup

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.meteocool.app.alerts.INTENSITY_LABELS
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.widget_allow
import com.meteocool.app.resources.widget_allow_location
import com.meteocool.app.resources.widget_area
import com.meteocool.app.resources.widget_area_country
import com.meteocool.app.resources.widget_area_local
import com.meteocool.app.resources.widget_area_regional
import com.meteocool.app.resources.widget_area_wide
import com.meteocool.app.resources.widget_cancel
import com.meteocool.app.resources.widget_current_location
import com.meteocool.app.resources.widget_dial
import com.meteocool.app.resources.widget_dial_one
import com.meteocool.app.resources.widget_dial_two
import com.meteocool.app.resources.widget_intensity
import com.meteocool.app.resources.widget_intensity_app
import com.meteocool.app.resources.widget_kind_clock
import com.meteocool.app.resources.widget_kind_forecast
import com.meteocool.app.resources.widget_kind_places
import com.meteocool.app.resources.widget_kind_radar
import com.meteocool.app.resources.widget_overlay
import com.meteocool.app.resources.widget_overlay_chart
import com.meteocool.app.resources.widget_overlay_map
import com.meteocool.app.resources.widget_overlay_next
import com.meteocool.app.resources.widget_pick_on_map
import com.meteocool.app.resources.widget_place
import com.meteocool.app.resources.widget_places
import com.meteocool.app.resources.widget_places_help
import com.meteocool.app.resources.widget_range
import com.meteocool.app.resources.widget_range_all
import com.meteocool.app.resources.widget_range_around_now
import com.meteocool.app.resources.widget_range_hour
import com.meteocool.app.resources.widget_range_two_hours
import com.meteocool.app.resources.widget_remove
import com.meteocool.app.resources.widget_save
import com.meteocool.app.resources.widget_search
import com.meteocool.app.resources.widget_search_empty
import com.meteocool.app.resources.widget_search_failed
import com.meteocool.app.resources.widget_search_hint
import com.meteocool.app.resources.widget_setup_title
import com.meteocool.app.resources.widget_show_map
import com.meteocool.app.resources.widget_use_current
import com.meteocool.app.ui.theme.MeteocoolTheme
import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.settings.ThemeMode
import com.meteocool.shared.widget.PlaceSearch
import com.meteocool.shared.widget.WidgetConfig
import com.meteocool.shared.widget.WidgetKind
import com.meteocool.shared.widget.WidgetPlace
import com.meteocool.shared.widget.WidgetRange
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** A widget kind's name, as the setup screen and the widget picker show it. */
val WidgetKind.title: StringResource
    get() = when (this) {
        WidgetKind.RADAR -> Res.string.widget_kind_radar
        WidgetKind.FORECAST -> Res.string.widget_kind_forecast
        WidgetKind.CLOCK -> Res.string.widget_kind_clock
        WidgetKind.PLACES -> Res.string.widget_kind_places
    }

/**
 * Sets up one home-screen widget of [kind], starting from [initial] when it is being
 * changed. Its place comes from the current location (offered only with the permission),
 * from picking it on the map, or from a search, which both work without the permission.
 */
@Composable
fun WidgetSetup(
    kind: WidgetKind,
    initial: WidgetConfig?,
    onSave: (WidgetConfig) -> Unit,
    onCancel: () -> Unit,
    settings: AppSettings = koinInject(),
) {
    val theme by settings.observe(GeneralSettings.THEME).collectAsState()
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MeteocoolTheme(dark, followSystem = theme == ThemeMode.SYSTEM) {
        Surface(Modifier.fillMaxSize()) {
            WidgetSetupScreen(kind, initial, onSave, onCancel)
        }
    }
}

@Composable
fun WidgetSetupScreen(
    kind: WidgetKind,
    initial: WidgetConfig?,
    onSave: (WidgetConfig) -> Unit,
    onCancel: () -> Unit,
    location: LocationProvider = koinInject(),
    search: PlaceSearch = koinInject(),
) {
    var config by remember { mutableStateOf(initial?.takeIf { it.kind == kind } ?: WidgetConfig(kind, places = emptyList())) }
    var picking by remember { mutableStateOf(false) }
    val permission by location.permission.collectAsState()
    val granted = permission == LocationPermission.GRANTED
    val requestPermission = rememberLocationPermissionRequest(location)
    val multiple = kind == WidgetKind.PLACES
    // The current location without the permission would only ever show "no location".
    val places = config.places.filter { granted || !it.current }

    fun add(place: WidgetPlace) {
        config = config.copy(
            places = if (multiple) (config.places.filterNot { it == place } + place).take(WidgetConfig.MAX_PLACES) else listOf(place),
        )
    }

    if (picking) {
        PlacePicker(
            onPicked = { add(it); picking = false },
            onCancel = { picking = false },
        )
        return
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.widget_setup_title, stringResource(kind.title)), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(if (multiple) Res.string.widget_places else Res.string.widget_place), style = MaterialTheme.typography.titleMedium)
        places.forEach { place ->
            val name = if (place.current) stringResource(Res.string.widget_current_location) else place.name
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { config = config.copy(places = config.places - place) }) {
                    Text(stringResource(Res.string.widget_remove, name))
                }
            }
        }
        if (multiple) Text(stringResource(Res.string.widget_places_help), style = MaterialTheme.typography.bodySmall)
        if (granted) {
            if (WidgetPlace.CURRENT !in places) {
                OutlinedButton(onClick = { add(WidgetPlace.CURRENT) }) { Text(stringResource(Res.string.widget_use_current)) }
            }
        } else {
            Text(stringResource(Res.string.widget_allow_location), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = requestPermission) { Text(stringResource(Res.string.widget_allow)) }
        }
        OutlinedButton(onClick = { picking = true }) { Text(stringResource(Res.string.widget_pick_on_map)) }
        PlaceSearchField(search, onPicked = ::add)

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        when (kind) {
            WidgetKind.RADAR -> {
                AreaChoice(config.zoom) { config = config.copy(zoom = it) }
                Choice(
                    Res.string.widget_overlay,
                    listOf(Res.string.widget_overlay_map, Res.string.widget_overlay_next, Res.string.widget_overlay_chart),
                    config.overlay,
                ) { config = config.copy(overlay = it) }
            }
            WidgetKind.FORECAST -> {
                RangeChoice(config.range) { config = config.copy(range = it) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.widget_show_map), Modifier.weight(1f))
                    Switch(config.showMap, onCheckedChange = { config = config.copy(showMap = it) })
                }
                if (config.showMap) AreaChoice(config.zoom) { config = config.copy(zoom = it) }
                IntensityChoice(config.threshold) { config = config.copy(threshold = it) }
            }
            WidgetKind.CLOCK -> {
                Choice(Res.string.widget_dial, listOf(Res.string.widget_dial_one, Res.string.widget_dial_two), config.dialHours - 1) {
                    config = config.copy(dialHours = it + 1)
                }
                IntensityChoice(config.threshold) { config = config.copy(threshold = it) }
            }
            WidgetKind.PLACES -> {
                RangeChoice(config.range) { config = config.copy(range = it) }
                IntensityChoice(config.threshold) { config = config.copy(threshold = it) }
            }
        }

        val result = config.copy(places = places)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.widget_cancel)) }
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { onSave(result) }, enabled = result.valid()) { Text(stringResource(Res.string.widget_save)) }
        }
    }
}

@Composable
private fun PlaceSearchField(search: PlaceSearch, onPicked: (WidgetPlace) -> Unit) {
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Null before the first search; then the results, or null again after a failure, see [failed].
    var results by remember { mutableStateOf<List<WidgetPlace>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run() {
        if (query.isBlank() || busy) return
        busy = true
        scope.launch {
            val found = search.search(query)
            failed = found == null
            results = found
            busy = false
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            query,
            onValueChange = { query = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            placeholder = { Text(stringResource(Res.string.widget_search_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { run() }),
        )
        Spacer(Modifier.padding(4.dp))
        Box(contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.padding(8.dp)) else
                Button(onClick = ::run, enabled = query.isNotBlank()) { Text(stringResource(Res.string.widget_search)) }
        }
    }
    when {
        failed -> Text(stringResource(Res.string.widget_search_failed), color = MaterialTheme.colorScheme.error)
        results?.isEmpty() == true -> Text(stringResource(Res.string.widget_search_empty))
        else -> results?.forEach { place ->
            TextButton(onClick = { onPicked(place); results = null; query = "" }, modifier = Modifier.fillMaxWidth()) {
                Text(place.name, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RangeChoice(range: WidgetRange, onChange: (WidgetRange) -> Unit) = Choice(
    Res.string.widget_range,
    listOf(Res.string.widget_range_hour, Res.string.widget_range_two_hours, Res.string.widget_range_around_now, Res.string.widget_range_all),
    range.ordinal,
) { onChange(WidgetRange.entries[it]) }

@Composable
private fun AreaChoice(zoom: Double, onChange: (Double) -> Unit) = Choice(
    Res.string.widget_area,
    listOf(Res.string.widget_area_local, Res.string.widget_area_regional, Res.string.widget_area_wide, Res.string.widget_area_country),
    WidgetConfig.ZOOMS.indexOf(zoom),
) { onChange(WidgetConfig.ZOOMS[it]) }

@Composable
private fun IntensityChoice(threshold: Int?, onChange: (Int?) -> Unit) = Choice(
    Res.string.widget_intensity,
    listOf(Res.string.widget_intensity_app) + INTENSITY_LABELS,
    if (threshold == null) 0 else AlertThresholds.INTENSITIES.indexOf(threshold) + 1,
) { onChange(if (it == 0) null else AlertThresholds.INTENSITIES[it - 1]) }

@Composable
private fun Choice(label: StringResource, options: List<StringResource>, selected: Int, onSelect: (Int) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    options.forEachIndexed { i, option ->
        Row(
            Modifier.fillMaxWidth().selectable(i == selected, role = Role.RadioButton) { onSelect(i) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(i == selected, onClick = null, modifier = Modifier.padding(8.dp))
            Text(stringResource(option))
        }
    }
}
