package com.meteocool.app.map.sheet

import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.Modifier

actual fun Modifier.keepSystemGesturesOff(): Modifier = systemGestureExclusion()
