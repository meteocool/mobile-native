package com.meteocool.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The redesigned Android app's tab theme (`styles_tabs.xml` in meteocool/android): blue accent. */
private val Light = lightColorScheme(
    primary = Color(0xFF2A6FC4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E3FF),
    onPrimaryContainer = Color(0xFF0B2A55),
    secondary = Color(0xFF2A6FC4),
    secondaryContainer = Color(0xFFD6E3FF),
    onSecondaryContainer = Color(0xFF0B2A55),
    tertiary = Color(0xFF8BCDD8),
    background = Color(0xFFFDFBFF),
    onBackground = Color(0xFF1A1C20),
    surface = Color(0xFFFDFBFF),
    onSurface = Color(0xFF1A1C20),
    surfaceContainer = Color(0xFFF1F3F9),
    surfaceContainerHigh = Color(0xFFEBEEF5),
    surfaceVariant = Color(0xFFE1E3EA),
    onSurfaceVariant = Color(0xFF5D626C),
    outline = Color(0xFFE1E3EA),
    outlineVariant = Color(0xFFE1E3EA),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF8C1D18),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA9C7FF),
    onPrimary = Color(0xFF0B2A55),
    primaryContainer = Color(0xFF1C4580),
    onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFA9C7FF),
    secondaryContainer = Color(0xFF1C4580),
    onSecondaryContainer = Color(0xFFD6E3FF),
    tertiary = Color(0xFF8BCDD8),
    background = Color(0xFF1A1C20),
    onBackground = Color(0xFFE3E2E6),
    surface = Color(0xFF1A1C20),
    onSurface = Color(0xFFE3E2E6),
    surfaceContainer = Color(0xFF212328),
    surfaceContainerHigh = Color(0xFF292B30),
    surfaceVariant = Color(0xFF43474E),
    onSurfaceVariant = Color(0xFFC2C7D0),
    outline = Color(0xFF43474E),
    outlineVariant = Color(0xFF43474E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Whether [MeteocoolTheme] is dark: the user's choice, else the system's. The map style follows it. */
val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
fun MeteocoolTheme(
    dark: Boolean = isSystemInDarkTheme(),
    followSystem: Boolean = true,
    content: @Composable () -> Unit,
) {
    SystemBarsAppearance(dark, followSystem)
    CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
