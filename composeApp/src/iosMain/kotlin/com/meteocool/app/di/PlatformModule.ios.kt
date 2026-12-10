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
    single<PlaceSearch> { DevicePlaceSearch() }
}
