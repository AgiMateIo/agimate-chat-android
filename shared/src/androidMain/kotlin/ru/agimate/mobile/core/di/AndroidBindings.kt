package ru.agimate.mobile.core.di

import android.app.Activity
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.push.AndroidAppVisibility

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

    // Явно, а не через @ContributesBinding: у AndroidAppVisibility два супертипа, а Metro 1.5.2 не
    // умеет выбирать привязываемый тип без boundType.
    @Provides
    @SingleIn(AppScope::class)
    fun appVisibility(impl: AndroidAppVisibility): AppVisibility = impl
}
