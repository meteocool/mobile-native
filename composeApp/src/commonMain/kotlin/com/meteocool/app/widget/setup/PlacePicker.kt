package com.meteocool.app.widget.setup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.meteocool.app.map.MapResources
import com.meteocool.app.map.MapSettings
import com.meteocool.app.map.MapStyle
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.widget_cancel
import com.meteocool.app.resources.widget_pick_confirm
import com.meteocool.app.resources.widget_pick_help
import com.meteocool.app.ui.theme.LocalDarkTheme
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.widget.PlaceSearch
import com.meteocool.shared.widget.WidgetPlace
import io.ktor.client.HttpClient
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position

/**
 * A full-screen map with a fixed pin in the middle: the place under the pin is the one
 * picked. It starts where the app's map last rested and needs no location permission.
 */
@Composable
fun PlacePicker(
    onPicked: (WidgetPlace) -> Unit,
    onCancel: () -> Unit,
    settings: AppSettings = koinInject(),
    client: HttpClient = koinInject(),
    search: PlaceSearch = koinInject(),
) {
    val dark = LocalDarkTheme.current
    val runtime = remember { createMapRuntime { resourceProvider = MapResources(client) } }
    DisposableEffect(runtime) { onDispose { runtime.close() } }
    val language = Locale.current.language
    val baseMap = settings[MapSettings.BASE_MAP]
    val style = remember(dark, language, baseMap) { BaseStyle.Json(MapStyle.json(dark, language, baseMap)) }
    val mapState = rememberMapState(
        runtime = runtime,
        baseStyle = style,
        initialCameraPosition = remember {
            CameraPosition(
                center = Position(settings[MapSettings.CAMERA_LON], settings[MapSettings.CAMERA_LAT]),
                zoom = maxOf(settings[MapSettings.CAMERA_ZOOM], 6.0),
            )
        },
    )
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(false) }
    val pin = MaterialTheme.colorScheme.primary

    Box(Modifier.fillMaxSize()) {
        MaplibreMap(
            modifier = Modifier.fillMaxSize(),
            state = mapState,
            cameraConstraints = CameraConstraints { minZoom = 2.0; maxZoom = 14.0 },
        )
        Canvas(Modifier.size(40.dp).align(Alignment.Center)) {
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(Color.White, radius = size.minDimension / 4 + 3.dp.toPx(), center = c)
            drawCircle(pin, radius = size.minDimension / 4, center = c)
            drawCircle(Color.White, radius = 3.dp.toPx(), center = c)
            drawCircle(pin, radius = size.minDimension / 2 - 1.dp.toPx(), center = c, style = Stroke(1.5.dp.toPx()))
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 3.dp,
            shadowElevation = 4.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.widget_pick_help), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCancel) { Text(stringResource(Res.string.widget_cancel)) }
                    Button(
                        enabled = !naming,
                        onClick = {
                            val at = mapState.cameraPosition.center
                            naming = true
                            scope.launch {
                                val name = search.nameOf(at.latitude, at.longitude)?.takeIf { it.isNotBlank() }
                                    ?: PlaceSearch.coordinates(at.latitude, at.longitude)
                                naming = false
                                onPicked(WidgetPlace(name.take(WidgetPlace.MAX_NAME), at.latitude, at.longitude))
                            }
                        },
                    ) { Text(stringResource(Res.string.widget_pick_confirm)) }
                }
            }
        }
    }
}
