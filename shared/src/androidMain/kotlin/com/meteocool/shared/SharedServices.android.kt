package com.meteocool.shared

import com.russhwolf.settings.Settings

/** The app's default SharedPreferences, through multiplatform-settings' no-arg factory. */
internal actual fun platformSettings(): Settings = Settings()
