package com.meteocool.app.core.share

import androidx.compose.runtime.Composable

/** Hands a text, such as a link, to the platform's share sheet. */
@Composable
expect fun rememberShare(): (text: String) -> Unit
