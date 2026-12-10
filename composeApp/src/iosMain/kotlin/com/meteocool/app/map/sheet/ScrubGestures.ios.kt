package com.meteocool.app.map.sheet

import androidx.compose.ui.Modifier

// iOS has no edge gesture here that would take a horizontal drag from the chart.
actual fun Modifier.keepSystemGesturesOff(): Modifier = this
