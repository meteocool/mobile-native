package com.meteocool.app.di

import android.content.Context
import com.meteocool.app.core.location.AndroidLocationProvider
import com.meteocool.app.core.location.LocationProvider
import org.koin.dsl.module

fun androidPlatformModule(context: Context) = module {
    single<Context> { context.applicationContext }
    single<LocationProvider> { AndroidLocationProvider(get()) }
}

/** Starts Koin for the Android app; the launcher activity calls it before `setContent`. */
fun initKoin(context: Context) = initKoin(androidPlatformModule(context))
