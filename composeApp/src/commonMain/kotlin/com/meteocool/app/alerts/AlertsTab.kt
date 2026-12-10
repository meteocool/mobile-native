package com.meteocool.app.alerts

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.ic_nav_alerts
import com.meteocool.app.resources.ic_nav_alerts_filled
import org.jetbrains.compose.resources.painterResource

/**
 * The Alerts tab's icon in the navigation bar. Owned here, so the alerts feature
 * can add its unread badge without touching the shell.
 */
@Composable
fun AlertsTabIcon(selected: Boolean) {
    Icon(painterResource(if (selected) Res.drawable.ic_nav_alerts_filled else Res.drawable.ic_nav_alerts), contentDescription = null)
}
