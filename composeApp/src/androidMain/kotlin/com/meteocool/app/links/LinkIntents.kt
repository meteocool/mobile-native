package com.meteocool.app.links

import android.content.Intent
import org.koin.mp.KoinPlatform

/** Hands the activity's [intent] to [AppLinks]: a tapped alert notification, or a map link. Anything else just shows the app. */
fun handleLinkIntent(intent: Intent?) {
    // Reopened from Recents, the old intent comes again: it was handled then.
    if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
    val links = KoinPlatform.getKoin().get<AppLinks>()
    when {
        intent.hasExtra(AppLinks.AlertTap.ID) -> links.openFromNotification(
            AppLinks.AlertTap(
                received = intent.longExtra(AppLinks.AlertTap.RECEIVED),
                latitude = intent.doubleExtra(AppLinks.AlertTap.LATITUDE),
                longitude = intent.doubleExtra(AppLinks.AlertTap.LONGITUDE),
            ),
        )
        intent.action == Intent.ACTION_VIEW -> intent.dataString?.let { links.open(it) }
    }
}

private fun Intent.longExtra(key: String): Long? = if (hasExtra(key)) getLongExtra(key, 0) else null

private fun Intent.doubleExtra(key: String): Double? = if (hasExtra(key)) getDoubleExtra(key, 0.0) else null
