package com.meteocool.app.alerts

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.ic_nav_alerts
import com.meteocool.app.resources.ic_nav_alerts_filled
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The Alerts tab's icon in the navigation bar, with the number of alerts not seen yet.
 * Owned here, so the alerts feature keeps its badge without touching the shell.
 */
@Composable
fun AlertsTabIcon(selected: Boolean) {
    val viewModel = koinViewModel<AlertsViewModel>()
    val unseen by viewModel.unseen.collectAsStateWithLifecycle()
    BadgedBox(badge = { if (unseen > 0) Badge { Text(if (unseen > 99) "99+" else unseen.toString()) } }) {
        Icon(painterResource(if (selected) Res.drawable.ic_nav_alerts_filled else Res.drawable.ic_nav_alerts), contentDescription = null)
    }
}
