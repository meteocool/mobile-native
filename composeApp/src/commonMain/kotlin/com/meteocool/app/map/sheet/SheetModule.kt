package com.meteocool.app.map.sheet

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val sheetModule = module {
    viewModelOf(::ForecastSheetViewModel)
}
