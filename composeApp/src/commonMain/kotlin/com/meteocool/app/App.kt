package com.meteocool.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.meteocool.app.ui.shell.AppShell
import com.meteocool.app.ui.theme.MeteocoolTheme
import com.meteocool.app.widget.WidgetLocationSync
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.settings.ThemeMode
import org.koin.compose.koinInject

/** The shared UI. The platform starts Koin (`initKoin`) before showing it. */
@Composable
fun App() {
    val theme by koinInject<AppSettings>().observe(GeneralSettings.THEME).collectAsState()
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    WidgetLocationSync()
    MeteocoolTheme(dark, followSystem = theme == ThemeMode.SYSTEM) {
        AppShell()
    }
}
