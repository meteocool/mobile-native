package com.meteocool.mobile.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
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
import com.meteocool.mobile.MainActivity
import com.meteocool.mobile.R
import com.meteocool.shared.SharedServices
import com.meteocool.shared.forecast.RainIntensity
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.units.RainRate
import com.meteocool.shared.widget.WidgetNowcast
import java.util.Date

/** What the widget shows: the nowcast, or that there is no position to show one for. */
class NowcastState internal constructor(val nowcast: WidgetNowcast?, val peak: String?, val colours: List<Int?> = emptyList())

private val Background = ColorProvider(day = Color(0xFFFDFBFF), night = Color(0xFF1A1C20))
private val OnBackground = ColorProvider(day = Color(0xFF1A1C20), night = Color(0xFFE3E2E6))
private val Muted = ColorProvider(day = Color(0xFF5D626C), night = Color(0xFFC2C7D0))
private val Track = ColorProvider(day = Color(0xFFE1E3EA), night = Color(0xFF43474E))
private val Accent = ColorProvider(day = Color(0xFF2A6FC4), night = Color(0xFFA9C7FF))

private const val BAR_AREA_DP = 48
private const val BARS_PER_GROUP = 6

/** The home-screen nowcast: when rain starts or stops at the user's location, over the next two hours. */
class NowcastWidget : ReloadingWidget<NowcastState>() {
    @Composable
    override fun Content(data: NowcastState, loading: Boolean) = NowcastContent(data)

    override suspend fun load(context: Context, id: GlanceId): NowcastState {
        val settings = SharedServices.appSettings()
        // Only while the app may use the location: revoking it also stops the stored fix being sent.
        val position = WidgetLocation.currentIfAllowed(context, settings) ?: return NowcastState(null, null)
        val nowcast = SharedServices.nowcastLoader(settings = settings).load(position.first, position.second)
        return NowcastState(
            nowcast,
            RainRate.ofDbz(nowcast.peakDbz, settings[GeneralSettings.UNITS], context.resources.configuration.locales[0].language),
            nowcast.colours(settings[GeneralSettings.RADAR_PALETTE]),
        )
    }
}

@Composable
private fun NowcastContent(state: NowcastState) {
    val context = LocalContext.current
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp).background(Background)
            .padding(12.dp).clickable(actionStartActivity<MainActivity>()),
    ) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                headline(context, state.nowcast),
                style = TextStyle(color = OnBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                modifier = GlanceModifier.defaultWeight(),
            )
            Image(
                ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = context.getString(R.string.widget_refresh),
                colorFilter = ColorFilter.tint(Accent),
                modifier = GlanceModifier.size(28.dp).padding(4.dp).clickable(actionRunCallback<RefreshAction>()),
            )
        }
        val nowcast = state.nowcast
        if (nowcast != null && nowcast.bars.isNotEmpty()) {
            Spacer(GlanceModifier.height(8.dp))
            Bars(nowcast, state.colours)
            Row(GlanceModifier.fillMaxWidth().padding(top = 2.dp)) {
                // The first bar is the latest observation, which can be a few steps old: label it with its clock time then, not "now".
                val first = if (System.currentTimeMillis() / 1000 - nowcast.start > nowcast.interval) {
                    clock(context, nowcast.start)
                } else {
                    context.getString(R.string.widget_now)
                }
                Text(first, style = TextStyle(color = Muted, fontSize = 11.sp))
                Spacer(GlanceModifier.defaultWeight())
                val minutes = nowcast.bars.size * nowcast.interval / 60
                Text(context.getString(R.string.widget_in_minutes, minutes), style = TextStyle(color = Muted, fontSize = 11.sp))
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        val footer = listOfNotNull(
            state.peak?.let { context.getString(R.string.widget_peak, it) },
            nowcast?.updated?.let { context.getString(R.string.widget_updated, clock(context, it)) },
        ).joinToString(" · ")
        if (footer.isNotEmpty()) Text(footer, style = TextStyle(color = Muted, fontSize = 11.sp), maxLines = 1)
    }
}

/** Glance allows at most ten children per row, so the bars are laid out in nested rows of [BARS_PER_GROUP]. */
@Composable
private fun Bars(nowcast: WidgetNowcast, colours: List<Int?>) {
    Row(GlanceModifier.fillMaxWidth().height(BAR_AREA_DP.dp), verticalAlignment = Alignment.Bottom) {
        nowcast.bars.indices.chunked(BARS_PER_GROUP).forEach { group ->
            Row(GlanceModifier.defaultWeight().height(BAR_AREA_DP.dp), verticalAlignment = Alignment.Bottom) {
                group.forEach { i ->
                    val bar = nowcast.bars[i]
                    val height = (bar.height * BAR_AREA_DP).coerceAtLeast(2f).dp
                    // The radar palette chosen in Settings, as the map and the forecast chart draw it.
                    val colour = colours.getOrNull(i)?.let { Color(it).let { c -> ColorProvider(day = c, night = c) } } ?: Track
                    Box(
                        GlanceModifier.defaultWeight().height(BAR_AREA_DP.dp).padding(horizontal = 1.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(GlanceModifier.fillMaxWidth().height(height).background(colour)) {}
                    }
                }
            }
        }
    }
}

private fun headline(context: Context, nowcast: WidgetNowcast?): String {
    if (nowcast == null) return context.getString(R.string.widget_no_location)
    val level = if (nowcast.level >= 0) levelName(context, nowcast.level) else ""
    return when (nowcast.kind) {
        WidgetNowcast.Kind.STARTS_IN -> if (nowcast.minutes <= 0) context.getString(R.string.widget_starts_now, level)
            else context.getString(R.string.widget_starts_in, level, nowcast.minutes)
        WidgetNowcast.Kind.RAINING_NOW -> context.getString(R.string.widget_raining, level)
        WidgetNowcast.Kind.DRY -> context.getString(R.string.widget_dry)
        WidgetNowcast.Kind.UNAVAILABLE -> context.getString(R.string.widget_unavailable)
    }
}

private fun clock(context: Context, epochSeconds: Long): String =
    DateFormat.getTimeFormat(context).format(Date(epochSeconds * 1000))

private fun levelName(context: Context, level: Int): String = context.getString(
    when (level) {
        RainIntensity.LIGHT -> R.string.widget_level_light
        RainIntensity.RAIN -> R.string.widget_level_rain
        RainIntensity.HEAVY -> R.string.widget_level_heavy
        else -> R.string.widget_level_very_heavy
    },
)

/** The refresh button: fetch again now. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        NowcastWidget().reload(context, glanceId)
    }
}
