package com.meteocool.app.ui.shell

import androidx.compose.runtime.Composable

/** Handles the system Back gesture while [enabled]; the innermost enabled handler wins. iOS has none. */
@Composable
expect fun SystemBack(enabled: Boolean, onBack: () -> Unit)
