package com.meteocool.app.alerts

import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_intensity_drizzle
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.ReceivedAlert
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A location provider that counts how often its position is read. */
internal class FakeLocation : LocationProvider {
    override val permission = MutableStateFlow(LocationPermission.GRANTED)
    private val position = MutableStateFlow<LatLon?>(null)
    var reads = 0
        private set

    override val location: MutableStateFlow<LatLon?>
        get() = position.also { reads++ }

    override fun start() = Unit

    override fun stop() = Unit

    override fun refreshPermission() = Unit
}

/** An [AlertsPlatform] that records what it posts and counts its position lookups. */
internal class FakePlatform(var lastKnown: LatLon? = null) : AlertsPlatform {
    override val notificationsAllowed = MutableStateFlow<Boolean?>(true)
    override val backgroundLocation: StateFlow<Boolean> = MutableStateFlow(true)
    override val backgroundOptionName = Res.string.alerts_intensity_drizzle
    val notified = mutableListOf<ReceivedAlert>()
    var lastKnownReads = 0
        private set

    override fun refreshPermissions() = Unit

    override suspend fun canNotify() = true

    override fun openNotificationSettings() = Unit

    override suspend fun notify(alert: ReceivedAlert) {
        notified += alert
    }

    override suspend fun notifyNotice(title: String, body: String) = Unit

    override fun cancelNotice() = Unit

    override fun clearDelivered() = Unit

    override fun openAppSettings() = Unit

    override fun schedule(enabled: Boolean) = Unit

    override fun lastKnownPlace(): LatLon? {
        lastKnownReads++
        return lastKnown
    }
}

internal class FakePush(override val available: Boolean) : PushProvider {
    override val source = PushSource.ANDROID

    override suspend fun token(): String? = null
}
