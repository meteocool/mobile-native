package com.meteocool.app.settings

import androidx.compose.runtime.Composable

/** The installed app's version name (`app.versionName` in gradle.properties). */
@Composable
expect fun appVersion(): String
