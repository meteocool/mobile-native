package com.meteocool.app

import androidx.compose.ui.window.ComposeUIViewController
import com.meteocool.app.di.initKoin
import com.meteocool.app.di.iosPlatformModule
import platform.UIKit.UIViewController

@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    initKoin(iosPlatformModule())
    return ComposeUIViewController { App() }
}
