package ru.agimate.mobile.core.di

import android.app.Activity
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Связывает вход графа [AndroidPlatformDeps], который шелл передаёт в `AppHost`, а тот — в фабрику, с
 * тем, что нужно потребителям: `Context`, конфигурацией сборки и классом активности для уведомлений.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AndroidBindings {
    @Provides
    @ApplicationContext
    fun applicationContext(deps: AndroidPlatformDeps): Context = deps.application

    @Provides
    fun appConfig(deps: AndroidPlatformDeps): AppConfig = deps.config

    @Provides
    fun mainActivityClass(deps: AndroidPlatformDeps): Class<out Activity> = deps.mainActivityClass
}
