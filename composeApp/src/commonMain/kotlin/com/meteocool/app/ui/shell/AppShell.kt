package com.meteocool.app.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.meteocool.app.alerts.AlertsScreen
import com.meteocool.app.alerts.AlertsTabIcon
import com.meteocool.app.map.MapScreen
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.ic_nav_map
import com.meteocool.app.resources.ic_nav_map_filled
import com.meteocool.app.resources.ic_nav_settings
import com.meteocool.app.resources.ic_nav_settings_filled
import com.meteocool.app.resources.tab_alerts
import com.meteocool.app.resources.tab_map
import com.meteocool.app.resources.tab_settings
import com.meteocool.app.settings.SettingsScreen
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

enum class Tab(val label: StringResource) {
    MAP(Res.string.tab_map),
    ALERTS(Res.string.tab_alerts),
    SETTINGS(Res.string.tab_settings),
}

/**
 * The bottom navigation and the three tabs. The map stays composed under the
 * other tabs, so its camera and loaded tiles survive a tab switch.
 */
@Composable
fun AppShell() {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    val selected = entry == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { tab = entry },
                        icon = { TabIcon(entry, selected) },
                        label = { Text(stringResource(entry.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            MapScreen(Modifier.padding(bottom = padding.calculateBottomPadding()), visible = tab == Tab.MAP)
            if (tab != Tab.MAP) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(padding)) {
                        when (tab) {
                            Tab.ALERTS -> AlertsScreen()
                            Tab.SETTINGS -> SettingsScreen()
                            Tab.MAP -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: Tab, selected: Boolean) {
    when (tab) {
        Tab.MAP -> Icon(painterResource(if (selected) Res.drawable.ic_nav_map_filled else Res.drawable.ic_nav_map), null)
        Tab.ALERTS -> AlertsTabIcon(selected)
        Tab.SETTINGS -> Icon(painterResource(if (selected) Res.drawable.ic_nav_settings_filled else Res.drawable.ic_nav_settings), null)
    }
}
