package com.meteocool.app.alerts

import androidx.compose.runtime.Composable
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.links.AppLinks
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_background_option_ios
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.ReceivedAlert
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.compose.resources.StringResource
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.NSURL
import platform.Foundation.currentLocale
import platform.Foundation.dateByAddingTimeInterval
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.languageCode
import platform.Foundation.localTimeZone
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationDefaultActionIdentifier
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume
import kotlin.math.floor

/** The BGTaskScheduler identifier; also listed in Info.plist under BGTaskSchedulerPermittedIdentifiers. */
const val RAIN_ALERT_TASK = "com.meteocool.mobile.rain-alerts"
private const val NOTICE_ID = "location-downgraded"

class IosAlertsPlatform : AlertsPlatform {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private val location = CLLocationManager()

    // Both managers hold their delegates weakly; these fields keep them alive.
    private val notificationDelegate = ForegroundBanners()
    private val locationDelegate = LocationDelegate()

    private val _notificationsAllowed = MutableStateFlow<Boolean?>(null)
    override val notificationsAllowed: StateFlow<Boolean?> = _notificationsAllowed.asStateFlow()

    private val _backgroundLocation = MutableStateFlow(readBackground())
    override val backgroundLocation: StateFlow<Boolean> = _backgroundLocation.asStateFlow()

    override val backgroundOptionName: StringResource = Res.string.alerts_background_option_ios

    init {
        center.delegate = notificationDelegate
        location.delegate = locationDelegate
        refreshPermissions()
    }

    override fun refreshPermissions() {
        _backgroundLocation.value = readBackground()
        readNotifications { allowed -> dispatch_async(dispatch_get_main_queue()) { _notificationsAllowed.value = allowed } }
    }

    override suspend fun canNotify(): Boolean = suspendCancellableCoroutine { done ->
        readNotifications { allowed -> done.resume(allowed == true) }
    }

    override fun openNotificationSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenNotificationSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }

    /** True, false, or null while iOS will still ask. */
    private fun readNotifications(result: (Boolean?) -> Unit) {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            result(
                when (settings?.authorizationStatus) {
                    UNAuthorizationStatusAuthorized, UNAuthorizationStatusProvisional, UNAuthorizationStatusEphemeral -> true
                    UNAuthorizationStatusNotDetermined -> null
                    else -> false
                },
            )
        }
    }

    fun requestNotifications() {
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { _, _ ->
            refreshPermissions()
        }
    }

    /** iOS asks for "Always" only after "While Using"; a second request goes to the system's own prompt. */
    fun requestBackground() = location.requestAlwaysAuthorization()

    override suspend fun notify(alert: ReceivedAlert) {
        val content = UNMutableNotificationContent().apply {
            setTitle(alert.title)
            setBody(alert.body)
            setSound(UNNotificationSound.defaultSound)
            setThreadIdentifier("rain-alerts")
            setUserInfo(
                buildMap<Any?, Any?> {
                    put(AlertPayload.ID, alert.id)
                    put(AlertPayload.RECEIVED, alert.received)
                    alert.latitude?.let { put(AlertPayload.LATITUDE, it) }
                    alert.longitude?.let { put(AlertPayload.LONGITUDE, it) }
                },
            )
        }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(alert.id, content, null), null)
    }

    /** A tap opens the app; the notice itself says where in Settings to change it. */
    override suspend fun notifyNotice(title: String, body: String) {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(body)
            setThreadIdentifier("rain-alerts-notice")
        }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(NOTICE_ID, content, null), null)
    }

    override fun cancelNotice() = center.removeDeliveredNotificationsWithIdentifiers(listOf(NOTICE_ID))

    override fun clearDelivered() = center.removeAllDeliveredNotifications()

    override fun openAppSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun schedule(enabled: Boolean) {
        val scheduler = BGTaskScheduler.sharedScheduler
        if (enabled) {
            val request = BGAppRefreshTaskRequest(RAIN_ALERT_TASK)
            request.earliestBeginDate = NSDate().dateByAddingTimeInterval(15.0 * 60)
            // Fails on the simulator and when Background App Refresh is off; the app check still runs on launch.
            scheduler.submitTaskRequest(request, null)
        } else {
            scheduler.cancelTaskRequestWithIdentifier(RAIN_ALERT_TASK)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun lastKnownPlace(): LatLon? =
        location.location?.coordinate?.useContents { LatLon(latitude, longitude) }

    private fun readBackground() = location.authorizationStatus == kCLAuthorizationStatusAuthorizedAlways

    /** Shows alerts as banners while the app is open, too, and opens the map when one is tapped. */
    private class ForegroundBanners : NSObject(), UNUserNotificationCenterDelegateProtocol {
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) {
            withCompletionHandler(UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound)
        }

        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            didReceiveNotificationResponse: UNNotificationResponse,
            withCompletionHandler: () -> Unit,
        ) {
            if (didReceiveNotificationResponse.actionIdentifier == UNNotificationDefaultActionIdentifier) {
                val info = didReceiveNotificationResponse.notification.request.content.userInfo
                val tap = AppLinks.AlertTap(
                    received = (info[AppLinks.AlertTap.RECEIVED] as? Number)?.toLong(),
                    latitude = (info[AppLinks.AlertTap.LATITUDE] as? Number)?.toDouble(),
                    longitude = (info[AppLinks.AlertTap.LONGITUDE] as? Number)?.toDouble(),
                )
                dispatch_async(dispatch_get_main_queue()) { KoinPlatform.getKoin().get<AppLinks>().openFromNotification(tap) }
            }
            withCompletionHandler()
        }
    }

    private inner class LocationDelegate : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
            _backgroundLocation.value = readBackground()
        }
    }
}

/**
 * Apple Push Notification service, switched off: it needs an Apple developer
 * account with a push key. See docs/ARCHITECTURE.md, "Switching push on".
 */
class ApnsPushProvider : PushProvider {
    override val available = false
    override val source = PushSource.IOS
    override suspend fun token(): String? = null
}

actual fun alertsPlatformModule() = module {
    single<AlertsPlatform> { IosAlertsPlatform() }
    single<PushProvider> { ApnsPushProvider() }
}

/** iOS asks once; after a "Don't Allow" only the system settings can turn notifications on. */
@Composable
actual fun rememberNotificationPermissionRequest(platform: AlertsPlatform): () -> Unit = {
    if (platform.notificationsAllowed.value == false) platform.openNotificationSettings()
    else (platform as? IosAlertsPlatform)?.requestNotifications()
}

@Composable
actual fun AlertsBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

@Composable
actual fun rememberBackgroundLocationRequest(platform: AlertsPlatform): () -> Unit =
    { (platform as? IosAlertsPlatform)?.requestBackground() }

private fun formatter(date: ULong, time: ULong) = NSDateFormatter().apply {
    dateStyle = date
    timeStyle = time
    locale = NSLocale.currentLocale
}

actual fun formatClock(epochSeconds: Long): String =
    formatter(NSDateFormatterNoStyle, NSDateFormatterShortStyle).stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochSeconds.toDouble()))

actual fun formatDateTime(epochSeconds: Long): String =
    formatter(NSDateFormatterShortStyle, NSDateFormatterShortStyle).stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochSeconds.toDouble()))

actual fun formatDate(epochMillis: Long): String =
    formatter(NSDateFormatterMediumStyle, NSDateFormatterNoStyle).stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0))

actual fun localDay(epochMillis: Long): Long {
    val offset = NSTimeZone.localTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0))
    return floor((epochMillis + offset * 1000L) / 86_400_000.0).toLong()
}

actual fun deviceLanguage(): String = NSLocale.currentLocale.languageCode
