package com.meteocool.mobile.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Declared in the manifest; Android calls it every `updatePeriodMillis` and when a widget is placed. */
class NowcastWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowcastWidget()

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Redraws every placed widget, e.g. when the app goes to the background with a fresh location. */
        fun refreshAll(context: Context) {
            val app = context.applicationContext
            scope.launch { NowcastWidget().updateAll(app) }
        }
    }
}
