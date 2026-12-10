package com.meteocool.app.alerts

import androidx.compose.runtime.Composable
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.settings_alerts
import com.meteocool.app.settings.SettingsSubPage

/**
 * STUB so the settings branch compiles on its own. The alerts feature owns this
 * file; on merge, take the alerts branch's version.
 */
@Composable
fun AlertsSettings(onBack: () -> Unit) {
    SettingsSubPage(Res.string.settings_alerts, onBack) {}
}
