package com.meteocool.app.map.sheet

import androidx.compose.ui.Modifier

/**
 * Keeps the system's own edge gestures off a control that is dragged sideways. The rain
 * chart and the frame slider span the screen's width, so on Android a scrub that starts near either end starts
 * inside the edge zone of the back gesture: the system takes it as back and closes the app.
 */
expect fun Modifier.keepSystemGesturesOff(): Modifier
