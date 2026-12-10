package com.meteocool.app.alerts

import androidx.compose.runtime.Composable
import com.meteocool.app.core.location.LatLon
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.ReceivedAlert
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.StringResource
import org.koin.core.module.Module

/**
 * What rain alerts need from the platform: local notifications, a periodic
 * background check, a position without starting location updates, and the two
 * permissions behind them. One instance lives in Koin.
 */
interface AlertsPlatform {
    /** Whether alerts may notify; null while the system will still ask. */
    val notificationsAllowed: StateFlow<Boolean?>

    /** Whether the location may be read while the app is closed ("Allow all the time", iOS "Always"). */
    val backgroundLocation: StateFlow<Boolean>

    /** The system's name for that choice, as the permission dialog shows it. */
    val backgroundOptionName: StringResource

    /** Re-reads both permissions, after a system dialog or a trip to the system settings. */
    fun refreshPermissions()

    /** Reads now, not from [notificationsAllowed], whether a notification would show; for background runs. */
    suspend fun canNotify(): Boolean

    /** Opens the system's notification settings for the app, for when the permission can no longer be asked for. */
    fun openNotificationSettings()

    /** Posts [alert] as a local notification; tapping it opens the app. */
    suspend fun notify(alert: ReceivedAlert)

    /** Runs [RainAlertMonitor.check] about every 15 minutes while [enabled], as often as the platform allows. */
    fun schedule(enabled: Boolean)

    /** The last position the system knows, without starting updates. */
    fun lastKnownPlace(): LatLon?
}

/**
 * Push through the meteocool backend: the server watches the radar and sends the
 * alert. Disabled on both platforms until the credentials exist (see
 * docs/ARCHITECTURE.md, "Switching push on"); while [available] is false the
 * on-device [RainAlertMonitor] raises the alerts.
 */
interface PushProvider {
    val available: Boolean
    val source: PushSource

    /** The FCM registration token or the APNs device token as hex; null without push. */
    suspend fun token(): String?
}

/** The platform's [AlertsPlatform] and [PushProvider]. */
expect fun alertsPlatformModule(): Module

/** Returns a function that asks for notification permission and refreshes [platform]. */
@Composable
expect fun rememberNotificationPermissionRequest(platform: AlertsPlatform): () -> Unit

/** Returns a function that asks for location while the app is closed and refreshes [platform]. */
@Composable
expect fun rememberBackgroundLocationRequest(platform: AlertsPlatform): () -> Unit

/** The local clock time of [epochSeconds], in the device's short format. */
expect fun formatClock(epochSeconds: Long): String

/** The local date and time of [epochSeconds], short format. */
expect fun formatDateTime(epochSeconds: Long): String

/** The local date of [epochMillis], medium format. */
expect fun formatDate(epochMillis: Long): String

/** The local calendar day of [epochMillis], as days since the epoch. */
expect fun localDay(epochMillis: Long): Long

/** The device language, e.g. "de". */
expect fun deviceLanguage(): String

/** System back while the alert settings page is shown; Android only, iOS has no back button. */
@Composable
expect fun AlertsBackHandler(enabled: Boolean, onBack: () -> Unit)
