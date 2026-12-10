package com.meteocool.shared

import com.meteocool.shared.alerts.AlertFeed
import com.meteocool.shared.alerts.AlertHistory
import com.meteocool.shared.alerts.AlertIntensity
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.alerts.PushApi
import com.meteocool.shared.alerts.PushRegistration
import com.meteocool.shared.alerts.PushRegistrationSettings
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.RainAlertDecision
import com.meteocool.shared.alerts.RainAlertRules
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.forecast.RainForecast
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RainAlertRulesTest {
    private val now = 1_800_000_000L
    private fun forecast(vararg values: Double?) = RainForecast(now, 300, values.toList(), 1, 20.0)

    @Test fun `approaching rain alerts within the lead time only`() {
        val f = forecast(0.0, 0.0, 0.0, 30.0, 42.0, 0.0, 0.0)
        assertEquals(RainAlertDecision.Quiet(rearm = false), RainAlertRules.decide(f, now, 5, armed = true))
        val alert = RainAlertRules.decide(f, now, 15, armed = true)
        assertEquals(RainAlertDecision.Alert(15, now + 900, now + 1500, 42.0), alert)
    }

    @Test fun `one alert per rain spell until a dry forecast re-arms`() {
        val f = forecast(0.0, 30.0, 0.0, 0.0)
        assertEquals(RainAlertDecision.Quiet(rearm = false), RainAlertRules.decide(f, now, 15, armed = false))
        assertEquals(RainAlertDecision.Quiet(rearm = true), RainAlertRules.decide(forecast(0.0, 0.0, 0.0), now, 15, armed = false))
    }

    @Test fun `rain already falling alerts with zero minutes`() {
        val decision = RainAlertRules.decide(forecast(25.0, 25.0, 0.0, 0.0), now, 15, armed = true)
        assertEquals(RainAlertDecision.Alert(0, now, now + 600, 25.0), decision)
    }

    @Test fun `missing radar is neither an alert nor dry`() {
        assertEquals(RainAlertDecision.Quiet(rearm = false), RainAlertRules.decide(null, now, 15, armed = true))
        assertEquals(RainAlertDecision.Quiet(rearm = false), RainAlertRules.decide(forecast(null, 30.0), now, 15, armed = true))
    }

    @Test fun `thresholds keep to the backend limits`() {
        assertEquals(20, AlertThresholds.clampIntensity(23))
        assertEquals(41, AlertThresholds.clampIntensity(41))
        assertEquals(5, AlertThresholds.clampAhead(1))
        assertEquals(45, AlertThresholds.clampAhead(90))
        assertEquals(20, AlertThresholds.clampAhead(23))
    }
}

class AlertHistoryTest {
    private val now = 1_800_000_000_000L
    private fun alert(id: String, received: Long, title: String = "Rain in 10 min", muted: Boolean = false, dbz: Double? = null) =
        ReceivedAlert(id, title, "Starts at 12:00", received, muted = muted, dbz = dbz)

    @Test fun `duplicates merge by id or by the same text within two minutes`() {
        val existing = listOf(alert("a", now - 60_000))
        val merged = AlertHistory.merged(existing, listOf(alert("a", now), alert("b", now), alert("c", now + 200_000 - 60_000 + 1)), now + 200_000)
        assertEquals(listOf("c", "a"), merged.map { it.id })
    }

    @Test fun `history keeps 14 days and at most 200 alerts newest first`() {
        val old = alert("old", now - AlertHistory.KEPT_MILLIS - 1)
        val many = (1..250).map { alert("n$it", now - it * 1000L, title = "t$it") }
        val merged = AlertHistory.merged(listOf(old), many, now)
        assertEquals(AlertHistory.MAX, merged.size)
        assertEquals("n1", merged.first().id)
        assertFalse(merged.any { it.id == "old" })
    }

    @Test fun `round trip and broken text`() {
        val alerts = listOf(alert("a", now, dbz = 42.0, muted = true))
        assertEquals(alerts, AlertHistory.decode(AlertHistory.encode(alerts)))
        assertEquals(emptyList(), AlertHistory.decode("not json"))
        assertEquals(emptyList(), AlertHistory.decode(""))
    }

    @Test fun `intensity buckets`() {
        assertEquals(AlertIntensity.UNKNOWN, AlertIntensity.of(null))
        assertEquals(AlertIntensity.LIGHT, AlertIntensity.of(20.0))
        assertEquals(AlertIntensity.MODERATE, AlertIntensity.of(30.0))
        assertEquals(AlertIntensity.HEAVY, AlertIntensity.of(40.0))
    }
}

class AlertFeedTest {
    private val day = 86_400_000L
    private fun alert(id: String, received: Long, muted: Boolean = false, dbz: Double? = null) =
        ReceivedAlert(id, id, "", received, muted = muted, dbz = dbz)

    @Test fun `badge counts delivered alerts after the seen mark`() {
        val alerts = listOf(alert("a", 100), alert("b", 200), alert("muted", 300, muted = true))
        assertEquals(2, AlertFeed.unseenCount(alerts, 0))
        assertEquals(1, AlertFeed.unseenCount(alerts, 100))
        assertEquals(300, AlertFeed.seenUntil(alerts, 50))
        assertEquals(500, AlertFeed.seenUntil(alerts, 500))
        assertEquals(7, AlertFeed.seenUntil(emptyList(), 7))
    }

    @Test fun `alerts group by day newest first with held-back apart`() {
        val alerts = listOf(alert("old", 1), alert("new", day + 5, dbz = 45.0), alert("mid", day + 1), alert("held", day + 2, muted = true))
        val list = AlertFeed.list(alerts, heavyOnly = false) { it / day }
        assertEquals(listOf(1L, 0L), list.days.map { it.day })
        assertEquals(listOf("new", "mid"), list.days.first().alerts.map { it.id })
        assertEquals(listOf("held"), list.heldBack.map { it.id })
        val heavy = AlertFeed.list(alerts, heavyOnly = true) { it / day }
        assertEquals(listOf("new"), heavy.days.flatMap { d -> d.alerts.map { it.id } })
        assertTrue(heavy.heldBack.isEmpty())
        assertTrue(AlertFeed.list(emptyList(), false) { it }.isEmpty)
    }
}

class AlertMuteTest {
    private val now = 1_800_000_000L
    private fun forecast(vararg values: Double?) = RainForecast(now, 300, values.toList(), 1, 20.0)

    @Test fun `timed mutes run for a day or a week`() {
        assertEquals(AlertMute(AlertMute.Length.DAY, now + 86_400), AlertMute.timed(1, now))
        assertEquals(AlertMute(AlertMute.Length.WEEK, now + 7 * 86_400), AlertMute.timed(7, now))
        assertTrue(AlertMute.timed(1, now).isActive(now + 86_399))
        assertFalse(AlertMute.timed(1, now).isActive(now + 86_400))
    }

    @Test fun `rain mute needs rain and follows the forecast`() {
        assertNull(AlertMute.rain(forecast(0.0, 0.0, 0.0), now))
        val raining = AlertMute.rain(forecast(25.0, 25.0, 0.0, 0.0), now)!!
        assertEquals(AlertMute(AlertMute.Length.RAIN, now + 600, rainBegan = true), raining)
        assertNull(raining.following(forecast(0.0, 0.0, 0.0), now))
        assertEquals(raining, raining.following(forecast(null, 0.0), now))
        assertNull(raining.following(forecast(0.0, 30.0, 0.0, 0.0), now))
        val approaching = AlertMute.rain(forecast(0.0, 30.0, 0.0, 0.0), now)!!
        assertEquals(AlertMute(AlertMute.Length.RAIN, now + 600), approaching)
        val longer = approaching.following(forecast(0.0, 30.0, 30.0, 0.0, 0.0), now)
        assertEquals(now + 900, longer?.until)
        val day = AlertMute.timed(1, now)
        assertEquals(day, day.following(forecast(0.0, 0.0, 0.0), now))
    }

    @Test fun `stored mutes round trip and expire`() {
        val mute = AlertMute.timed(7, now)
        assertEquals(mute, AlertMute.active(AlertMute.encode(mute), now))
        assertNull(AlertMute.active(AlertMute.encode(mute), now + 8 * 86_400))
        assertEquals("", AlertMute.encode(null))
        assertNull(AlertMute.decode("{broken"))
    }
}

class PushRegistrationTest {
    private val settings = PushRegistrationSettings(
        token = "t".repeat(64), source = PushSource.IOS, aheadMinutes = 17, intensityDbz = 99,
        lang = "de", locationPermission = "always",
    )

    @Test fun `payload carries the backend's fields`() {
        val body = PushRegistration.payload(48.1, 11.6, 12.0, 1_800_000_000, settings)
        assertEquals("ios", body["source"]!!.jsonPrimitive.content)
        assertEquals(15, body["ahead"]!!.jsonPrimitive.int)
        assertEquals(20, body["intensity"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, body["pausedUntil"])
        assertFalse(body["androidDataAlerts"]!!.jsonPrimitive.boolean)
        val android = PushRegistration.payload(0.0, 0.0, 0.0, 0, settings.copy(source = PushSource.ANDROID, pausedUntil = 5))
        assertTrue(android["androidDataAlerts"]!!.jsonPrimitive.boolean)
        assertEquals(JsonPrimitive(5L), android["pausedUntil"])
    }

    @Test fun `tokens and languages`() {
        assertFalse(PushRegistration.isValidToken(null))
        assertFalse(PushRegistration.isValidToken("short"))
        assertTrue(PushRegistration.isValidToken("a".repeat(32)))
        assertFalse(PushRegistration.isValidToken("a".repeat(193)))
        assertEquals("de", PushRegistration.lang("de-AT"))
        assertEquals("nb", PushRegistration.lang("no"))
        assertEquals("en", PushRegistration.lang("ja_JP"))
    }

    @Test fun `api posts json and reports failure`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        var status = HttpStatusCode.OK
        val api = PushApi(
            HttpClient(MockEngine { request ->
                requests += request.url.toString() to (request.body as TextContent).text
                if (status == HttpStatusCode.OK) respond("{}") else respondError(status)
            }),
            api = "https://api.test",
        )
        assertTrue(api.unregister("abc"))
        assertEquals("https://api.test/unregister" to """{"token":"abc"}""", requests.single())
        status = HttpStatusCode.InternalServerError
        assertFalse(api.register(PushRegistration.payload(0.0, 0.0, 0.0, 0, settings)))
        assertEquals("https://api.test/post_location", requests.last().first)
    }
}
