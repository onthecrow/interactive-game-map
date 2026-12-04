package com.onthecrow.interactivegamemap.map.di

import com.onthecrow.interactivegamemap.map.AndroidPreferencesStorage
import com.onthecrow.interactivegamemap.map.PreferencesStorage
import com.onthecrow.interactivegamemap.map.view.MapsSdkCrashGuard
import org.koin.dsl.bind
import org.koin.dsl.module

internal actual val mapPlatformModule = module {
    single { AndroidPreferencesStorage(get()) } bind PreferencesStorage::class
    // At the launch, after the crash reporter: its Crashlytics handles the crashes the guard lets through
    single(createdAtStart = true) { MapsSdkCrashGuard(get()).also { it.install() } }
}
