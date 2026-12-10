package com.meteocool.app.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.di.initKoin
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_background_option_android
import com.meteocool.app.resources.alerts_channel_description
import com.meteocool.app.resources.alerts_channel_name
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private const val CHANNEL = "rain_alerts"
private const val WORK = "rain-alerts"
private const val ALERT_ID = 1
private const val NOTICE_ID = 2

class AndroidAlertsPlatform(private val context: Context) : AlertsPlatform {
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private val _notificationsAllowed = MutableStateFlow(readNotifications())
    override val notificationsAllowed: StateFlow<Boolean?> = _notificationsAllowed.asStateFlow()

    private val _backgroundLocation = MutableStateFlow(readBackground())
    override val backgroundLocation: StateFlow<Boolean> = _backgroundLocation.asStateFlow()

    override val backgroundOptionName: StringResource = Res.string.alerts_background_option_android

    override fun refreshPermissions() {
        _notificationsAllowed.value = readNotifications()
        _backgroundLocation.value = readBackground()
    }

    override suspend fun canNotify(): Boolean = readNotifications()

    override fun openNotificationSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override suspend fun notify(alert: ReceivedAlert) {
        if (!readNotifications()) return
        createChannel()
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            putExtra(AlertPayload.ID, alert.id)
            putExtra(AlertPayload.RECEIVED, alert.received)
            alert.latitude?.let { putExtra(AlertPayload.LATITUDE, it) }
            alert.longitude?.let { putExtra(AlertPayload.LONGITUDE, it) }
        }
        val tap = launch?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        // One notification at a time: a newer alert replaces the older one.
        notifications.notify(CHANNEL, ALERT_ID, build(alert.title, alert.body, tap))
    }

    override suspend fun notifyNotice(title: String, body: String) {
        if (!readNotifications()) return
        createChannel()
        val tap = PendingIntent.getActivity(context, 1, appSettingsIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications.notify(CHANNEL, NOTICE_ID, build(title, body, tap))
    }

    override fun cancelNotice() = notifications.cancel(CHANNEL, NOTICE_ID)

    override fun clearDelivered() {
        notifications.cancel(CHANNEL, ALERT_ID)
        notifications.cancel(CHANNEL, NOTICE_ID)
    }

    override fun openAppSettings() {
        context.startActivity(appSettingsIntent())
    }

    private fun appSettingsIntent() =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private suspend fun createChannel() = notifications.createNotificationChannel(
        NotificationChannel(CHANNEL, getString(Res.string.alerts_channel_name), NotificationManager.IMPORTANCE_HIGH)
            .apply { description = getString(Res.string.alerts_channel_description) },
    )

    private fun build(title: String, body: String, tap: PendingIntent?) = Notification.Builder(context, CHANNEL)
        .setSmallIcon(smallIcon())
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(Notification.BigTextStyle().bigText(body))
        .setCategory(Notification.CATEGORY_RECOMMENDATION)
        .setAutoCancel(true)
        .apply { tap?.let(::setContentIntent) }
        .build()

    override fun schedule(enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (enabled) {
            // Without a connection there is no forecast to check.
            val request = PeriodicWorkRequestBuilder<RainAlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(WORK)
        }
    }

    @SuppressLint("MissingPermission")
    override fun lastKnownPlace(): LatLon? {
        if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION) && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        return manager.getProviders(true)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { LatLon(it.latitude, it.longitude) }
    }

    /** The app's status-bar icon lives in the Android app module; fall back to a system icon. */
    @SuppressLint("DiscouragedApi")
    private fun smallIcon(): Int =
        context.resources.getIdentifier("ic_stat_rain", "drawable", context.packageName)
            .takeIf { it != 0 } ?: android.R.drawable.ic_dialog_info

    // Before Android 13 notifications are on unless the user turned them off; from 13 they need POST_NOTIFICATIONS.
    private fun readNotifications(): Boolean = notifications.areNotificationsEnabled()

    private fun readBackground(): Boolean =
        Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

/** The periodic background check. WorkManager may run it in a fresh process, so it starts Koin itself. */
class RainAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        initKoin(applicationContext)
        KoinPlatform.getKoin().get<RainAlertMonitor>().check()
        return Result.success()
    }
}

/**
 * Firebase Cloud Messaging, switched off: com.meteocool.mobile is not registered
 * in the meteocool Firebase project yet. See docs/ARCHITECTURE.md, "Switching push on".
 */
class FcmPushProvider : PushProvider {
    override val available = false
    override val source = PushSource.ANDROID
    override suspend fun token(): String? = null
}

actual fun alertsPlatformModule() = module {
    single<AlertsPlatform> { AndroidAlertsPlatform(get()) }
    single<PushProvider> { FcmPushProvider() }
}

/**
 * Asks for POST_NOTIFICATIONS while Android still shows the dialog. Once it no longer
 * does (denied twice, granted but switched off, or before Android 13), opens the
 * app's notification settings instead.
 */
@Composable
actual fun rememberNotificationPermissionRequest(platform: AlertsPlatform): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { platform.refreshPermissions() }
    val activity = LocalContext.current.findActivity()
    val settings = koinInject<AppSettings>()
    return {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val canAsk = Build.VERSION.SDK_INT >= 33 && activity != null &&
            activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED &&
            (!settings[AlertKeys.NOTIFICATIONS_ASKED] || activity.shouldShowRequestPermissionRationale(permission))
        if (canAsk) {
            settings[AlertKeys.NOTIFICATIONS_ASKED] = true
            launcher.launch(permission)
        } else {
            platform.openNotificationSettings()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
actual fun AlertsBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun rememberBackgroundLocationRequest(platform: AlertsPlatform): () -> Unit {
    // From Android 11 this opens the app's location settings, where the user picks "Allow all the time".
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { platform.refreshPermissions() }
    return {
        if (Build.VERSION.SDK_INT >= 29) launcher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else platform.refreshPermissions()
    }
}

actual fun formatClock(epochSeconds: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochSeconds * 1000))

actual fun formatDateTime(epochSeconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochSeconds * 1000))

actual fun formatDate(epochMillis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMillis))

actual fun localDay(epochMillis: Long): Long =
    Math.floorDiv(epochMillis + TimeZone.getDefault().getOffset(epochMillis), 86_400_000L)

actual fun deviceLanguage(): String = Locale.getDefault().language
