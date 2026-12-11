package com.meteocool.app.di

import com.meteocool.app.core.location.DevicePlaceSearch
import com.meteocool.app.core.location.IosLocationProvider
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.deviceGeocoder
import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.widget.PlaceSearch
import kotlin.time.Clock
import org.koin.dsl.module

fun iosPlatformModule() = module {
    single<LocationProvider> { IosLocationProvider() }
    factory { PlaceName(deviceGeocoder()) { Clock.System.now().toEpochMilliseconds() } }
    // The shared setup screen and map picker inject it. iOS widgets are set up in the
    // system edit sheet instead, so nothing on iOS shows them yet; the binding keeps the
    // shared UI complete for when it does.
    single<PlaceSearch> { DevicePlaceSearch() }
}
