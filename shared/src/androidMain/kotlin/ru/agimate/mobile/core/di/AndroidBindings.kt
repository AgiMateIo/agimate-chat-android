package ru.agimate.mobile.core.di

import android.app.Activity
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.app.PlatformDeps
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.push.AndroidAppVisibility

/**
 * Связывает общий вход графа [PlatformDeps], который шелл передаёт в `AppHost`, а тот — в фабрику,
 * с тем, что нужно Android-потребителям: `Context`, конфигурацией сборки и классом активности для
 * уведомлений.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AndroidBindings {
    @Provides
    @ApplicationContext
    fun applicationContext(deps: PlatformDeps): Context = (deps as AndroidPlatformDeps).application

    @Provides
    fun appConfig(deps: PlatformDeps): AppConfig = deps.config

    @Provides
    fun mainActivityClass(deps: PlatformDeps): Class<out Activity> =
        (deps as AndroidPlatformDeps).mainActivityClass

    // Явно, а не через @ContributesBinding: у AndroidAppVisibility два супертипа, а Metro 1.5.2 не
    // умеет выбирать привязываемый тип без boundType.
    @Provides
    @SingleIn(AppScope::class)
    fun appVisibility(impl: AndroidAppVisibility): AppVisibility = impl
}
