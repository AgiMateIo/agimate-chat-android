package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Область жизни приложения: для работы, которая не должна умирать вместе с экраном. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@ContributesTo(AppScope::class)
@BindingContainer
object CoroutinesModule {

    @Provides
    @SingleIn(AppScope::class)
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
