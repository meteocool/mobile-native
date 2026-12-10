package com.meteocool.app.map

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val mapModule = module {
    viewModelOf(::MapViewModel)
}
