package com.meteocool.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import com.meteocool.app.di.initKoin
import com.meteocool.app.widget.setup.WidgetSetup
import com.meteocool.shared.SharedServices
import com.meteocool.shared.widget.WidgetConfigs
import kotlinx.coroutines.launch

/**
 * Sets up a configurable widget: Android starts it when the widget is placed, and again
 * from the widget's title or its "reconfigure" entry. Until saved the result stays
 * cancelled, so backing out of a new widget removes it again.
 */
class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        val kind = kindOf(this, appWidgetId)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || kind == null) {
            finish()
            return
        }
        initKoin(applicationContext)
        val settings = SharedServices.appSettings()
        setContent {
            WidgetSetup(
                kind = kind,
                initial = WidgetConfigs.load(settings, appWidgetId),
                onSave = { config ->
                    WidgetConfigs.save(settings, appWidgetId, config)
                    ConfiguredWidgets.schedule(applicationContext)
                    lifecycleScope.launch {
                        val glanceId = GlanceAppWidgetManager(applicationContext).getGlanceIdBy(appWidgetId)
                        widgetFor(kind).update(applicationContext, glanceId)
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                        finish()
                    }
                },
                onCancel = { finish() },
            )
        }
    }
}
