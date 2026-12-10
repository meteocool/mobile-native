package com.meteocool.app

import androidx.compose.ui.window.ComposeUIViewController
import com.meteocool.app.alerts.AlertsPlatform
import com.meteocool.app.di.initKoin
import com.meteocool.app.di.iosPlatformModule
import com.meteocool.app.links.AppLinks
import org.koin.mp.KoinPlatform
import platform.UIKit.UIViewController

@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    initKoin(iosPlatformModule())
    return ComposeUIViewController { App() }
}

/**
 * Installs the notification delegate before launch finishes, as iOS requires for a
 * tap that cold-starts the app to reach it. The Swift app calls it from its initialiser.
 */
@Suppress("unused")
fun prepareLaunch() {
    initKoin(iosPlatformModule())
    KoinPlatform.getKoin().get<AlertsPlatform>()
}

/** Opens a `meteocool://` link handed to the app; false for one that is not the map's. */
@Suppress("unused")
fun openLink(url: String): Boolean {
    initKoin(iosPlatformModule())
    return KoinPlatform.getKoin().get<AppLinks>().open(url)
}
