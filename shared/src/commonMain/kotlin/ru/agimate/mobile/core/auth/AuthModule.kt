package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
@BindingContainer
object AuthModule {

    /** Отдельной зависимостью — чтобы в тестах окно повтора можно было прокрутить руками. */
    @Provides
    @SingleIn(AppScope::class)
    fun clock(): TokenRefresher.Clock = TokenRefresher.Clock.System
}
