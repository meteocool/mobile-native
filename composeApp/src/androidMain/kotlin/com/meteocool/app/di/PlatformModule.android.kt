package com.meteocool.app.di

import android.content.Context
import com.meteocool.app.core.location.AndroidLocationProvider
import com.meteocool.app.core.location.DevicePlaceSearch
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.deviceGeocoder
import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.widget.PlaceSearch
import org.koin.dsl.module

fun androidPlatformModule(context: Context) = module {
    single<Context> { context.applicationContext }
    single<LocationProvider> { AndroidLocationProvider(get()) }
    factory { PlaceName(deviceGeocoder(get()), ::nowMillis) }
    single<PlaceSearch> { DevicePlaceSearch(get()) }
}

/** Starts Koin for the Android app; `MeteocoolApplication.onCreate` calls it once per process. */
fun initKoin(context: Context) = initKoin(androidPlatformModule(context))

private fun nowMillis() = kotlin.time.Clock.System.now().toEpochMilliseconds()
