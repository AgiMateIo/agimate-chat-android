package ru.agimate.mobile.data

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import retrofit2.Retrofit
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.data.agents.AgentsApi
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.push.PushApi
import ru.agimate.mobile.data.user.UserApi
import ru.agimate.mobile.data.views.ViewsApi
import ru.agimate.mobile.data.webchat.WebchatApi

/**
 * Retrofit-интерфейсы этого слоя, ходящие с авторизацией.
 *
 * Модуль лежит в `data`, а не рядом с клиентом в `core/network`: собирает он именно эти
 * интерфейсы, и от того, где он лежит, зависит направление зависимости между слоями. Отсюда
 * `core/network` — уже только про транспорт: конверт, заголовки, обновление токена, — и о том,
 * какие ресурсы существуют, ничего не знает.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object ApiModule {

    @Provides
    @SingleIn(AppScope::class)
    fun userApi(@AuthedClient retrofit: Retrofit): UserApi = retrofit.create(UserApi::class.java)

    @Provides
    @SingleIn(AppScope::class)
    fun webchatApi(@AuthedClient retrofit: Retrofit): WebchatApi =
        retrofit.create(WebchatApi::class.java)

    @Provides
    @SingleIn(AppScope::class)
    fun agentsApi(@AuthedClient retrofit: Retrofit): AgentsApi =
        retrofit.create(AgentsApi::class.java)

    @Provides
    @SingleIn(AppScope::class)
    fun viewsApi(@AuthedClient retrofit: Retrofit): ViewsApi = retrofit.create(ViewsApi::class.java)

    @Provides
    @SingleIn(AppScope::class)
    fun filesApi(@AuthedClient retrofit: Retrofit): FilesApi = retrofit.create(FilesApi::class.java)

    @Provides
    @SingleIn(AppScope::class)
    fun pushApi(@AuthedClient retrofit: Retrofit): PushApi = retrofit.create(PushApi::class.java)
}
