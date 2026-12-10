package com.meteocool.app

import androidx.compose.runtime.Composable
import com.meteocool.app.ui.shell.AppShell
import com.meteocool.app.ui.theme.MeteocoolTheme

/** The shared UI. The platform starts Koin (`initKoin`) before showing it. */
@Composable
fun App() {
    MeteocoolTheme {
        AppShell()
    }
}
