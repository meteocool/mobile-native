package com.meteocool.mobile

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.meteocool.app.App
import com.meteocool.app.di.initKoin
import com.meteocool.app.links.handleLinkIntent
import com.meteocool.mobile.widget.ConfiguredWidgets
import com.meteocool.mobile.widget.NowcastWidgetReceiver

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Phones stay in portrait, as the Android app; tablets rotate.
        if (resources.configuration.smallestScreenWidthDp < 600) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        initKoin(applicationContext)
        // A recreated activity has handled its intent already.
        if (savedInstanceState == null) handleLinkIntent(intent)
        setContent { App() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLinkIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // The app has just saved a fresh location fix; let the widgets use it. Not on a
        // rotation or other configuration change: the app stays in front then.
        if (!isChangingConfigurations) {
            NowcastWidgetReceiver.refreshAll(this)
            // Each configured widget loads a forecast and a map; switching apps back and
            // forth should not reload them every time.
            val now = SystemClock.elapsedRealtime()
            if (ConfiguredWidgets.anyPlaced(this) && now - lastConfiguredRefresh >= CONFIGURED_REFRESH_MIN_MS) {
                lastConfiguredRefresh = now
                ConfiguredWidgets.refreshAll(this)
            }
        }
    }

    private companion object {
        const val CONFIGURED_REFRESH_MIN_MS = 5 * 60 * 1000L
        var lastConfiguredRefresh = -CONFIGURED_REFRESH_MIN_MS
    }
}
