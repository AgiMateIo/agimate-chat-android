package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import retrofit2.Retrofit
import ru.agimate.mobile.core.network.AuthedClient

@ContributesTo(AppScope::class)
@BindingContainer
object AuthModule {

    /**
     * Способы входа — единственная часть авторизации, ходящая с токеном: остальное живёт в
     * [AuthApi] на клиенте без авторизации. Провайдер здесь, а не среди api данных, потому что
     * интерфейс принадлежит этому пакету.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun authMethodsApi(@AuthedClient retrofit: Retrofit): AuthMethodsApi =
        retrofit.create(AuthMethodsApi::class.java)

    /** Отдельной зависимостью — чтобы в тестах окно повтора можно было прокрутить руками. */
    @Provides
    @SingleIn(AppScope::class)
    fun clock(): TokenRefresher.Clock = TokenRefresher.Clock.System
}
