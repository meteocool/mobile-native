package com.meteocool.shared

import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.share.AlertLink
import com.meteocool.shared.share.LinkTime
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.share.MapLink.Overlay
import com.meteocool.shared.share.MapTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapLinkParseTest {
    /** 2026-10-06 12:35 UTC. */
    private val noon = 1_791_290_100L

    @Test
    fun frameTimesReadBackWhatTheLinksWrite() {
        assertEquals("20261006T1235Z", MapLink.frameLink(noon))
        assertEquals(noon, MapLink.parseFrame("20261006T1235Z"))
        listOf(0L, 951_782_400L, 4_102_444_800L, -86_400L, noon - noon % 60).forEach {
            assertEquals(it, MapLink.parseFrame(MapLink.frameLink(it)), "round trip of $it")
        }
    }

    @Test
    fun frameTimesRejectWhatIsNotADate() {
        listOf("20260231T1200Z", "20261306T1200Z", "20261006T2400Z", "20261006T1260Z", "2026-10-06", "20261006T1235", "").forEach {
            assertNull(MapLink.parseFrame(it), it)
        }
    }

    @Test
    fun aSharedLinkReadsBackItsView() {
        val link = MapLink.url(
            view = MapLink.View(48.13743, 11.57549, 8.5),
            product = "merged",
            overlays = mapOf(Overlay.LIGHTNING to true, Overlay.CELLS to false, Overlay.STATIONS to true),
            stationParameter = "temperature",
            window = RadarArchive.Window(noon - 5400, noon + 5400, noon),
            time = noon,
            nowSeconds = noon,
            language = "de",
        )
        val target = assertNotNull(MapLink.parse(link))
        assertEquals(48.13743, target.lat)
        assertEquals(11.57549, target.lon)
        assertEquals(8.5, target.zoom)
        assertEquals("merged", target.product)
        assertEquals(mapOf(Overlay.CELLS to false, Overlay.LIGHTNING to true, Overlay.STATIONS to true), target.overlays)
        assertEquals("temperature", target.stationParameter)
        assertEquals(noon, target.time)
        assertEquals(noon - 5400, target.from)
        assertEquals(noon + 5400, target.to)
    }

    @Test
    fun theAppSchemeOpensTheMapWithOrWithoutAQuery() {
        assertEquals(MapTarget.EMPTY, MapLink.parse("meteocool://map"))
        assertEquals(MapTarget.EMPTY, MapLink.parse("meteocool://map/"))
        assertEquals(MapTarget.EMPTY, MapLink.parse("METEOCOOL://MAP?"))
        val target = assertNotNull(MapLink.parse("meteocool://map?latLonZ=52.5,13.4,7&t=20261006T1235Z"))
        assertEquals(52.5, target.lat)
        assertEquals(13.4, target.lon)
        assertEquals(7.0, target.zoom)
        assertEquals(noon, target.time)
    }

    @Test
    fun linksThatAreNotTheMapAreRefused() {
        listOf(
            "https://app.meteocool.com/",
            "https://app.meteocool.com",
            "https://app.meteocool.com/about?latLonZ=1,2,3",
            "https://evil.example/?latLonZ=1,2,3",
            "https://app.meteocool.com:8443/?latLonZ=1,2,3",
            "https://user@app.meteocool.com/?latLonZ=1,2,3",
            "http://app.meteocool.com/?latLonZ=1,2,3",
            "meteocool://settings?x=1",
            "meteocool:map",
            "not a link",
            "",
        ).forEach { assertNull(MapLink.parse(it), it) }
    }

    @Test
    fun brokenParametersAreLeftOut() {
        val target = assertNotNull(MapLink.parse("https://app.meteocool.com/?latLonZ=95,13,7&product=%3Cx%3E&overlays=rain,-cells&t=soon"))
        assertNull(target.lat)
        assertNull(target.lon)
        assertNull(target.zoom)
        assertNull(target.product)
        assertNull(target.time)
        assertEquals(mapOf(Overlay.CELLS to false), target.overlays)
        assertTrue(!target.hasView)
    }

    @Test
    fun percentEscapesAreDecoded() {
        val target = assertNotNull(MapLink.parse("https://app.meteocool.com/?latLonZ=48.1%2C11.5%2C9#ignored"))
        assertEquals(48.1, target.lat)
        assertEquals(11.5, target.lon)
    }

    @Test
    fun anAlertLinksToItsPlaceAndGridFrame() {
        val received = (noon + 140) * 1000
        val alert = ReceivedAlert(id = "a", title = "Rain", body = "", received = received, latitude = 48.137431, longitude = -0.000001)
        val link = assertNotNull(AlertLink.url(alert, received + 60_000))
        assertEquals("meteocool://map?layer=radar&latLonZ=48.13743,0,9&t=20261006T1235Z", link)
        val target = assertNotNull(MapLink.parse(link))
        assertEquals(noon, target.time)
        assertEquals(9.0, target.zoom)
    }

    @Test
    fun anAlertWithoutAPlaceOrTooOldHasNoLink() {
        val alert = ReceivedAlert(id = "a", title = "Rain", body = "", received = noon * 1000, latitude = 48.0, longitude = 11.0)
        assertNull(AlertLink.url(alert.copy(latitude = null), noon * 1000))
        assertNull(AlertLink.url(alert.copy(longitude = 200.0), noon * 1000))
        assertNull(AlertLink.url(alert, noon * 1000 + AlertLink.REACH_MILLIS + 1))
        assertNull(AlertLink.url(alert, noon * 1000 - 1))
    }
}

class LinkTimeTest {
    private val now = 1_791_290_100L
    private val live = RadarFrames((0..24).map { RadarFrame(step = now - 7200 + it * 300L, tileId = "t$it", upstreamTime = 0, forecast = false) })
    private val coverage = RadarArchive.Coverage(now - 30 * 86_400L, now)

    @Test
    fun noTimeIsNothingToResolve() {
        assertNull(LinkTime.resolve(MapTarget(lat = 1.0, lon = 2.0), live, coverage))
    }

    @Test
    fun aMomentOnTheLiveTimelineSelectsIt() {
        assertEquals(LinkTime.Live(now - 600), LinkTime.resolve(MapTarget(time = now - 610), live, coverage))
        assertEquals(LinkTime.Live(now - 600), LinkTime.resolve(MapTarget(time = now - 610), live, null))
    }

    @Test
    fun anOlderMomentOpensTheArchiveAroundIt() {
        val time = now - 86_400L
        val expected = RadarArchive.window(time, coverage)!!
        assertEquals(LinkTime.Archive(expected), LinkTime.resolve(MapTarget(time = time), live, coverage))
    }

    @Test
    fun anArchiveLinkReopensItsOwnWindow() {
        val time = now - 86_400L
        val target = MapTarget(time = time, from = time - 3600, to = time + 1800)
        assertEquals(LinkTime.Archive(RadarArchive.Window(time - 3600, time + 1800, time)), LinkTime.resolve(target, live, coverage))
    }

    @Test
    fun anArchiveWindowTooLongIsReplacedByTheUsualOne() {
        val time = now - 86_400L
        val target = MapTarget(time = time, from = time - 86_400, to = time + 3600)
        assertEquals(LinkTime.Archive(RadarArchive.window(time, coverage)!!), LinkTime.resolve(target, live, coverage))
    }

    @Test
    fun aMomentNeitherHasIsUnavailable() {
        assertEquals(LinkTime.Unavailable, LinkTime.resolve(MapTarget(time = now - 60 * 86_400L), live, coverage))
        assertEquals(LinkTime.Unavailable, LinkTime.resolve(MapTarget(time = now - 86_400L), live, null))
    }
}
