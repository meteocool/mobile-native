package com.meteocool.app.alerts

import com.meteocool.shared.alerts.AlertHistory
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [AlertRepository]: the history, the badge and the mute, all kept in the settings. */
class AlertRepositoryTest {
    private val settings = StoredAppSettings(MapSettings())
    private val repository = AlertRepository(settings)
    private val now = AlertRepository.nowMillis()

    private fun alert(id: String, received: Long = now, muted: Boolean = false) =
        ReceivedAlert(id = id, title = "Rain $id", body = "soon", received = received, muted = muted)

    /** The repository's flows update on [Dispatchers.Default]: wait for them in real time, not the test's virtual time. */
    private suspend fun <T> awaitValue(flow: StateFlow<T>, predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { flow.first(predicate) } }

    private fun stored() = AlertHistory.decode(settings[AlertKeys.HISTORY])

    @Test
    fun `an alert recorded twice is kept once, newest first`() = runTest {
        repository.record(alert("a", now - 60_000))
        repository.record(alert("b"))
        repository.record(alert("a", now - 60_000))
        assertEquals(listOf("b", "a"), stored().map { it.id })
        assertEquals(listOf("b", "a"), awaitValue(repository.alerts) { it.size == 2 }.map { it.id })
    }

    @Test
    fun `the badge counts delivered alerts until they are seen`() = runTest {
        repository.record(alert("a"))
        repository.record(alert("held", muted = true))
        assertEquals(1, awaitValue(repository.unseen) { it == 1 })

        awaitValue(repository.alerts) { it.size == 2 }
        repository.markSeen()
        assertEquals(now, settings[AlertKeys.SEEN_UNTIL])
        assertEquals(0, awaitValue(repository.unseen) { it == 0 })
    }

    @Test
    fun `clear empties the history`() = runTest {
        repository.record(alert("a"))
        repository.clear()
        assertEquals(emptyList(), stored())
    }

    @Test
    fun `a mute is stored and lifted`() = runTest {
        val mute = AlertMute(AlertMute.Length.DAY, until = AlertRepository.nowSeconds() + 3_600)
        repository.setMute(mute)
        assertEquals(mute, awaitValue(repository.mute) { it != null })

        repository.setMute(null)
        assertNull(awaitValue(repository.mute) { it == null })
        assertEquals("", settings[AlertKeys.MUTE])
    }
}
