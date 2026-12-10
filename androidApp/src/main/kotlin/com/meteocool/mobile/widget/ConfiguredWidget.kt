package com.meteocool.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.meteocool.app.alerts.AlertKeys
import com.meteocool.mobile.MainActivity
import com.meteocool.mobile.R
import com.meteocool.shared.SharedServices
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.widget.WidgetConfig
import com.meteocool.shared.widget.WidgetConfigs
import com.meteocool.shared.widget.WidgetForecast
import com.meteocool.shared.widget.WidgetKind
import com.meteocool.shared.widget.WidgetPlace
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit

private val Background = androidx.glance.color.ColorProvider(day = Color(0xFFFDFBFF), night = Color(0xFF1A1C20))
private val OnBackground = androidx.glance.color.ColorProvider(day = Color(0xFF1A1C20), night = Color(0xFFE3E2E6))
private val Muted = androidx.glance.color.ColorProvider(day = Color(0xFF5D626C), night = Color(0xFFC2C7D0))
private val Accent = androidx.glance.color.ColorProvider(day = Color(0xFF2A6FC4), night = Color(0xFFA9C7FF))
/** The bitmaps' dry track: one grey that reads on both backgrounds. */
private val TRACK = Color(0xFF8E939C).copy(alpha = 0.45f).toArgb()

/** One place of a widget, resolved to a position, with its forecast if there is one. */
private class PlaceState(val place: WidgetPlace, val lat: Double?, val lon: Double?, val forecast: WidgetForecast?)

private class ConfiguredState(
    val appWidgetId: Int,
    val config: WidgetConfig?,
    val places: List<PlaceState> = emptyList(),
    val map: Bitmap? = null,
    val chart: Bitmap? = null,
    val dial: Bitmap? = null,
)

/**
 * The four configurable home-screen widgets, one Glance widget per [kind]. Each placed
 * widget has its own [WidgetConfig], set up in [WidgetSetupActivity]; until then it asks
 * to be set up.
 */
abstract class ConfiguredWidget(val kind: WidgetKind) : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val loadedAt = getAppWidgetState<Preferences>(context, PreferencesGlanceStateDefinition, id)[RELOAD] ?: 0L
        val initial = load(context, appWidgetId)
        provideContent {
            // update() on a running session only recomposes; provideGlance doesn't run again. So a
            // config saved in setup, a refresh or the periodic work bumps RELOAD, and that loads anew.
            val reload = currentState(RELOAD) ?: 0L
            var state by remember { mutableStateOf(initial) }
            LaunchedEffect(reload) { if (reload != loadedAt) state = load(context, appWidgetId) }
            Content(state)
        }
    }

    /** Loads the widget [id] again, its config included, and redraws it, whether or not its session is running. */
    suspend fun reload(context: Context, id: GlanceId) {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply { this[RELOAD] = (this[RELOAD] ?: 0L) + 1 }
        }
        update(context, id)
    }

    /** [reload] for every placed widget of this kind. */
    suspend fun reloadAll(context: Context) {
        GlanceAppWidgetManager(context).getGlanceIds(javaClass).forEach { reload(context, it) }
    }

    private suspend fun load(context: Context, appWidgetId: Int): ConfiguredState {
        val settings = SharedServices.appSettings()
        val config = WidgetConfigs.load(settings, appWidgetId)?.takeIf { it.kind == kind }
            ?: return ConfiguredState(appWidgetId, null)
        val api = SharedServices.api()
        val now = System.currentTimeMillis() / 1000
        val threshold = config.thresholdOr(settings[AlertKeys.INTENSITY]).toDouble()
        val manager = AppWidgetManager.getInstance(context)
        val options = manager.getAppWidgetOptions(appWidgetId)
        val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 110
        val widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 110
        val shown = if (kind == WidgetKind.PLACES) {
            config.places.take(WidgetConfigs.visiblePlaceCount(heightDp, context.resources.configuration.fontScale))
        } else config.places.take(1)
        val places = shown.map { place ->
            val position = if (place.current) WidgetLocation.currentIfAllowed(context, settings) else place.lat!! to place.lon!!
            val forecast = position?.let { (lat, lon) ->
                WidgetForecast.of(api.forecast(lat, lon, threshold), now, config.chartRange, config.dialHours)
            }
            PlaceState(place, position?.first, position?.second, forecast)
        }
        val palette = settings[GeneralSettings.RADAR_PALETTE]
        val first = places.firstOrNull()
        val forecast = first?.forecast
        // The map only next to a forecast that is there: a map without one would look current when it isn't.
        val map = if (config.showsMap && forecast != null && first.lat != null && first.lon != null) {
            val wide = kind == WidgetKind.FORECAST || widthDp > heightDp * 1.4
            loadMap(api, first.lat, first.lon, config.zoom, wide, palette)
        } else null
        val chart = forecast?.takeIf {
            kind == WidgetKind.FORECAST || (kind == WidgetKind.RADAR && config.overlay == 2)
        }?.let { WidgetDrawing.chart(it.chart, palette, TRACK) }
        val dial = forecast?.takeIf { kind == WidgetKind.CLOCK }?.let {
            val start = Calendar.getInstance().apply { timeInMillis = (it.dial.firstOrNull()?.time ?: it.asOf) * 1000 }
            WidgetDrawing.dial(it.dial, start.get(Calendar.MINUTE), palette, TRACK)
        }
        return ConfiguredState(appWidgetId, config, places, map, chart, dial)
    }

    private suspend fun loadMap(api: MeteocoolApi, lat: Double, lon: Double, zoom: Double, wide: Boolean, palette: String): Bitmap? =
        api.mapPreview(lat, lon, zoom, wide, palette)?.let { WidgetDrawing.map(it) }
}

private val RELOAD = longPreferencesKey("reload")

class RadarWidget : ConfiguredWidget(WidgetKind.RADAR)
class ForecastWidget : ConfiguredWidget(WidgetKind.FORECAST)
class ClockWidget : ConfiguredWidget(WidgetKind.CLOCK)
class PlacesWidget : ConfiguredWidget(WidgetKind.PLACES)

@Composable
private fun Content(state: ConfiguredState) {
    val context = LocalContext.current
    val config = state.config
    val setup = Intent(context, WidgetSetupActivity::class.java)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, state.appWidgetId)
        .setData(Uri.parse("meteocool-widget://setup/${state.appWidgetId}"))
    val root = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp).background(Background)
    if (config == null) {
        Box(root.padding(12.dp).clickable(actionStartActivity(setup)), contentAlignment = Alignment.Center) {
            Text(context.getString(R.string.widget_set_up), style = TextStyle(color = OnBackground, fontSize = 14.sp))
        }
        return
    }
    Column(root.padding(12.dp)) {
        val first = state.places.firstOrNull()
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val title = if (config.kind == WidgetKind.PLACES) context.getString(R.string.widget_places_name)
                else first?.let { placeName(context, it.place) } ?: ""
            Text(
                title,
                style = TextStyle(color = OnBackground, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(setup)),
            )
            Image(
                ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = context.getString(R.string.widget_refresh),
                colorFilter = ColorFilter.tint(Accent),
                modifier = GlanceModifier.size(28.dp).padding(4.dp).clickable(actionRunCallback<RefreshConfiguredAction>()),
            )
        }
        when (config.kind) {
            WidgetKind.PLACES -> state.places.forEach { place ->
                Row(
                    GlanceModifier.fillMaxWidth().padding(vertical = 3.dp).clickable(actionStartActivity(openMap(context, place, config.zoom))),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(placeName(context, place.place), style = TextStyle(color = OnBackground, fontSize = 13.sp), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                    Text(summary(context, place), style = TextStyle(color = Muted, fontSize = 12.sp), maxLines = 1)
                }
            }
            else -> first?.let { place ->
                val open = GlanceModifier.clickable(actionStartActivity(openMap(context, place, config.zoom)))
                val showSummary = config.kind != WidgetKind.RADAR || config.overlay != 0
                if (showSummary) Text(summary(context, place), style = TextStyle(color = Muted, fontSize = 13.sp), maxLines = 2, modifier = open.padding(top = 2.dp))
                state.dial?.let {
                    Box(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 4.dp).then(open), contentAlignment = Alignment.Center) {
                        Image(ImageProvider(it), contentDescription = summary(context, place), contentScale = ContentScale.Fit, modifier = GlanceModifier.fillMaxSize())
                        Text(context.getString(R.string.widget_hours, config.dialHours), style = TextStyle(color = Muted, fontSize = 12.sp))
                    }
                }
                state.chart?.let {
                    Image(ImageProvider(it), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxWidth().height(40.dp).padding(top = 6.dp).then(open))
                }
                state.map?.let {
                    Image(ImageProvider(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 6.dp).cornerRadius(12.dp).then(open))
                }
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        val asOf = state.places.firstNotNullOfOrNull { it.forecast?.asOf }
        Text(
            asOf?.let { context.getString(R.string.widget_as_of, clock(context, it)) } ?: context.getString(R.string.widget_tap_refresh),
            style = TextStyle(color = Muted, fontSize = 11.sp),
            maxLines = 1,
        )
    }
}

private fun placeName(context: Context, place: WidgetPlace) =
    if (place.current) context.getString(R.string.widget_current_place) else place.name

private fun summary(context: Context, place: PlaceState): String {
    if (place.lat == null) return context.getString(R.string.widget_no_location)
    return when (val s = place.forecast?.summary) {
        null, WidgetForecast.Summary.Unavailable -> context.getString(R.string.widget_unavailable)
        is WidgetForecast.Summary.RainUntil -> s.end?.let { context.getString(R.string.widget_rain_until, clock(context, it)) }
            ?: context.getString(R.string.widget_rain_continues)
        is WidgetForecast.Summary.RainFrom -> context.getString(R.string.widget_rain_from, clock(context, s.start))
        is WidgetForecast.Summary.DryThrough -> context.getString(R.string.widget_dry_through, clock(context, s.end))
    }
}

/** Opens the app's map at the place, as a shared link would. */
private fun openMap(context: Context, place: PlaceState, zoom: Double): Intent {
    val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
    if (place.lat != null && place.lon != null) intent.data = Uri.parse("meteocool://map?latLonZ=${place.lat},${place.lon},$zoom")
    return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

private fun clock(context: Context, epochSeconds: Long): String =
    DateFormat.getTimeFormat(context).format(Date(epochSeconds * 1000))

/** The widget [kind] the placed widget [appWidgetId] belongs to, from its receiver. */
internal fun kindOf(context: Context, appWidgetId: Int): WidgetKind? =
    when (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider?.className) {
        RadarWidgetReceiver::class.java.name -> WidgetKind.RADAR
        ForecastWidgetReceiver::class.java.name -> WidgetKind.FORECAST
        ClockWidgetReceiver::class.java.name -> WidgetKind.CLOCK
        PlacesWidgetReceiver::class.java.name -> WidgetKind.PLACES
        else -> null
    }

internal fun widgetFor(kind: WidgetKind): ConfiguredWidget = when (kind) {
    WidgetKind.RADAR -> RadarWidget()
    WidgetKind.FORECAST -> ForecastWidget()
    WidgetKind.CLOCK -> ClockWidget()
    WidgetKind.PLACES -> PlacesWidget()
}

/** The refresh button: fetch again now. */
class RefreshConfiguredAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val kind = kindOf(context, GlanceAppWidgetManager(context).getAppWidgetId(glanceId)) ?: return
        widgetFor(kind).reload(context, glanceId)
    }
}

abstract class ConfiguredWidgetReceiver(kind: WidgetKind) : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = widgetFor(kind)

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        ConfiguredWidgets.schedule(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val settings: AppSettings = SharedServices.appSettings()
        appWidgetIds.forEach { WidgetConfigs.delete(settings, it) }
    }
}

class RadarWidgetReceiver : ConfiguredWidgetReceiver(WidgetKind.RADAR)
class ForecastWidgetReceiver : ConfiguredWidgetReceiver(WidgetKind.FORECAST)
class ClockWidgetReceiver : ConfiguredWidgetReceiver(WidgetKind.CLOCK)
class PlacesWidgetReceiver : ConfiguredWidgetReceiver(WidgetKind.PLACES)

object ConfiguredWidgets {
    private const val PERIODIC_WORK = "configured-widgets-periodic"
    private const val NOW_WORK = "configured-widgets-now"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Every 15 minutes, the shortest period WorkManager allows; a radar frame comes every five. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<ConfiguredWidgetsWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Redraws every placed configurable widget now, e.g. when the app has a fresh location. */
    fun refreshAll(context: Context) {
        val request = OneTimeWorkRequestBuilder<ConfiguredWidgetsWorker>().setConstraints(network).build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /** Whether any configurable widget is placed, so the periodic work isn't kept for none. */
    internal fun anyPlaced(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return listOf(RadarWidgetReceiver::class.java, ForecastWidgetReceiver::class.java, ClockWidgetReceiver::class.java, PlacesWidgetReceiver::class.java)
            .any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    internal fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK)
    }
}

class ConfiguredWidgetsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!ConfiguredWidgets.anyPlaced(applicationContext)) {
            ConfiguredWidgets.cancel(applicationContext)
            return Result.success()
        }
        WidgetKind.entries.forEach { widgetFor(it).reloadAll(applicationContext) }
        return Result.success()
    }
}
