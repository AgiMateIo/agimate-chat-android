package ru.agimate.mobile.data.user

import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Path
import ru.agimate.mobile.core.network.ApiEnvelope

interface UserApi {

    /** Да, `user` дважды — так исторически устроен путь профиля, это не опечатка. */
    @GET("user/user/me")
    suspend fun me(): ApiEnvelope<UserDto>

    /**
     * Активные входы, свежие сверху. Отозванные и истёкшие не приходят вовсе — всё, что в списке,
     * живое. Слэш на конце значим: без него 404.
     */
    @GET("user/sessions/")
    suspend fun sessions(): ApiEnvelope<List<DeviceSessionDto>>

    @DELETE("user/sessions/{id}")
    suspend fun revokeSession(@Path("id") id: String): ApiEnvelope<String>
}
