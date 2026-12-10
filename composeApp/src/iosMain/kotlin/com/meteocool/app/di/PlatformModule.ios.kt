package com.meteocool.app.di

import com.meteocool.app.core.location.IosLocationProvider
import com.meteocool.app.core.location.LocationProvider
import org.koin.dsl.module

fun iosPlatformModule() = module {
    single<LocationProvider> { IosLocationProvider() }
}
