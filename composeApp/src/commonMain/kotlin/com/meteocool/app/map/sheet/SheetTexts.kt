package com.meteocool.app.map.sheet

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.intl.Locale
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_beyond
import com.meteocool.app.resources.sheet_dry_through
import com.meteocool.app.resources.sheet_duration_hours
import com.meteocool.app.resources.sheet_duration_hours_minutes
import com.meteocool.app.resources.sheet_duration_minutes
import com.meteocool.app.resources.sheet_ends_in
import com.meteocool.app.resources.sheet_lasts
import com.meteocool.app.resources.sheet_level_extreme
import com.meteocool.app.resources.sheet_level_heavy
import com.meteocool.app.resources.sheet_level_light
import com.meteocool.app.resources.sheet_level_rain
import com.meteocool.app.resources.sheet_level_very_heavy
import com.meteocool.app.resources.sheet_minutes_ago
import com.meteocool.app.resources.sheet_minutes_ahead
import com.meteocool.app.resources.sheet_now
import com.meteocool.app.resources.sheet_peak
import com.meteocool.app.resources.sheet_raining_now
import com.meteocool.app.resources.sheet_starts_in
import com.meteocool.app.resources.sheet_unavailable
import com.meteocool.shared.forecast.ForecastSummary.Duration
import com.meteocool.shared.forecast.ForecastSummary.Headline
import com.meteocool.shared.forecast.RainIntensity
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/** The words for the sheet's data, from the string resources. Wording follows the redesigned Android app. */
internal object SheetTexts {
    @Composable
    fun headline(headline: Headline): String = when (headline) {
        is Headline.StartsIn -> stringResource(Res.string.sheet_starts_in, level(headline.level), span(headline.minutes))
        is Headline.RainingNow -> stringResource(Res.string.sheet_raining_now, level(headline.level))
        is Headline.Dry -> stringResource(Res.string.sheet_dry_through, clockTime(headline.throughSeconds))
        Headline.Unavailable -> stringResource(Res.string.sheet_unavailable)
    }

    @Composable
    fun duration(duration: Duration): String = when (duration) {
        is Duration.Lasts -> stringResource(Res.string.sheet_lasts, span(duration.minutes))
        is Duration.EndsIn -> stringResource(Res.string.sheet_ends_in, span(duration.minutes))
        Duration.BeyondForecast -> stringResource(Res.string.sheet_beyond)
    }

    @Composable
    fun peak(mmPerHour: Double): String = stringResource(Res.string.sheet_peak, decimal(mmPerHour))

    @Composable
    fun level(level: Int): String = stringResource(
        when (level) {
            RainIntensity.LIGHT -> Res.string.sheet_level_light
            RainIntensity.RAIN -> Res.string.sheet_level_rain
            RainIntensity.HEAVY -> Res.string.sheet_level_heavy
            RainIntensity.VERY_HEAVY -> Res.string.sheet_level_very_heavy
            else -> Res.string.sheet_level_extreme
        },
    )

    /** "25 min", "1 h", "1 h 20 min". */
    @Composable
    fun span(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> stringResource(Res.string.sheet_duration_minutes, m)
            m == 0 -> stringResource(Res.string.sheet_duration_hours, h)
            else -> stringResource(Res.string.sheet_duration_hours_minutes, h, m)
        }
    }

    /** Minutes from now as a chart tick or a timeline step: "Now", "+30 min", "−15 min". */
    @Composable
    fun offset(minutes: Int): String = when {
        minutes == 0 -> stringResource(Res.string.sheet_now)
        minutes > 0 -> stringResource(Res.string.sheet_minutes_ahead, minutes)
        else -> stringResource(Res.string.sheet_minutes_ago, -minutes)
    }

    /** One decimal, with the locale's separator for the languages the app ships. */
    @Composable
    private fun decimal(value: Double): String {
        val tenths = (value * 10).roundToInt()
        val separator = if (Locale.current.language == "de") "," else "."
        return "${tenths / 10}$separator${abs(tenths % 10)}"
    }
}
