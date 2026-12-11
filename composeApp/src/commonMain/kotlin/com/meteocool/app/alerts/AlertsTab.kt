package com.meteocool.app.alerts

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_downgraded_body
import com.meteocool.app.resources.alerts_downgraded_dismiss
import com.meteocool.app.resources.alerts_downgraded_settings
import com.meteocool.app.resources.alerts_downgraded_title
import com.meteocool.app.resources.ic_nav_alerts
import com.meteocool.app.resources.ic_nav_alerts_filled
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The Alerts tab's icon in the navigation bar, with the number of alerts not seen yet.
 * Owned here, so the alerts feature keeps its badge without touching the shell. Always
 * composed, so it also does the alerts' work on resume: clearing delivered notifications
 * and explaining a location downgrade.
 */
@Composable
fun AlertsTabIcon(selected: Boolean) {
    val viewModel = koinViewModel<AlertsViewModel>()
    val unseen by viewModel.unseen.collectAsStateWithLifecycle()
    val downgraded by viewModel.downgraded.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    if (downgraded) LocationDowngradedDialog(viewModel)
    BadgedBox(badge = { if (unseen > 0) Badge { Text(if (unseen > 99) "99+" else unseen.toString()) } }) {
        Icon(painterResource(if (selected) Res.drawable.ic_nav_alerts_filled else Res.drawable.ic_nav_alerts), contentDescription = null)
    }
}

/** Location "all the time" was taken back while alerts are on: they now use where the app was last opened. */
@Composable
private fun LocationDowngradedDialog(viewModel: AlertsViewModel) {
    AlertDialog(
        onDismissRequest = viewModel::dismissDowngraded,
        title = { Text(stringResource(Res.string.alerts_downgraded_title)) },
        text = { Text(stringResource(Res.string.alerts_downgraded_body, stringResource(viewModel.platform.backgroundOptionName))) },
        confirmButton = {
            TextButton(onClick = { viewModel.dismissDowngraded(); viewModel.platform.openAppSettings() }) {
                Text(stringResource(Res.string.alerts_downgraded_settings))
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismissDowngraded) { Text(stringResource(Res.string.alerts_downgraded_dismiss)) }
        },
    )
}
