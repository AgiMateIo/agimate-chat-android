package ru.agimate.mobile.core.di

import android.app.Application
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides

/**
 * Связывает вход графа [Application], который `AgiMateApp` передаёт в фабрику, с [ApplicationContext]:
 * потребителям нужен `Context`, а сам Android отдаёт графу только `Application`.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AndroidBindings {
    @Provides
    @ApplicationContext
    fun applicationContext(application: Application): Context = application
}
