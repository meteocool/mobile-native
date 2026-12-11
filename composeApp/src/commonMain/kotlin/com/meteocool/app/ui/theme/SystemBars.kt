package com.meteocool.app.ui.theme

import androidx.compose.runtime.Composable

/**
 * Makes the platform's status bar follow the app theme, which may differ from the system one.
 * With [followSystem], the platform keeps tracking the system appearance itself.
 */
@Composable
internal expect fun SystemBarsAppearance(dark: Boolean, followSystem: Boolean)
