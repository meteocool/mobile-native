package com.meteocool.shared

import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One [StoredAppSettings] is shared by the main thread, WorkManager and widget updates. */
class AppSettingsThreadingTest {
    @Test
    fun observersStartedWhileOtherThreadsWriteEndOnTheStoredValue() {
        repeat(50) { round ->
            // The store itself is not under test: a synchronized map stands in for SharedPreferences.
            val settings = StoredAppSettings(MapSettings(ConcurrentHashMap()))
            val keys = (0 until 8).map { SettingKey.int("test.key$it", -1) }
            val pool = Executors.newFixedThreadPool(8)
            val start = CountDownLatch(1)
            val flows = ConcurrentHashMap<Int, kotlinx.coroutines.flow.StateFlow<Int>>()
            keys.forEachIndexed { i, key ->
                pool.execute {
                    start.await()
                    repeat(100) { n -> settings[key] = n }
                }
                pool.execute {
                    start.await()
                    flows[i] = settings.observe(key)
                }
            }
            start.countDown()
            pool.shutdown()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "round $round timed out")
            keys.forEachIndexed { i, key ->
                assertEquals(settings[key], flows.getValue(i).value, "round $round, ${key.name}")
                assertEquals(99, settings.observe(key).value)
            }
        }
    }
}
