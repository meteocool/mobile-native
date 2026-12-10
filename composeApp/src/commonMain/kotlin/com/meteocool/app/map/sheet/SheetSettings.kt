package com.meteocool.app.map.sheet

import com.meteocool.shared.settings.SettingKey

/** The forecast sheet's persisted choices. */
object SheetSettings {
    /** Whether the reader left the sheet collapsed to its headline. */
    val COLLAPSED = SettingKey.boolean("sheet.collapsed", false)
}
