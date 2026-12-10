package com.meteocool.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.meteocool.app.App
import com.meteocool.app.di.initKoin
import com.meteocool.mobile.widget.NowcastWidgetReceiver

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        initKoin(applicationContext)
        setContent { App() }
    }

    override fun onStop() {
        super.onStop()
        // The app has just saved a fresh location fix; let the widgets use it. Not on a
        // rotation or other configuration change: the app stays in front then.
        if (!isChangingConfigurations) NowcastWidgetReceiver.refreshAll(this)
    }
}
