package ru.agimate.mobile.data.user

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.pathSegment

@SingleIn(AppScope::class)
class UserApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /** Да, `user` дважды — так исторически устроен путь профиля, это не опечатка. */
    suspend fun me(): ApiEnvelope<UserDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "user/user/me",
            decode = envelope(UserDto.serializer()),
        )

    /**
     * Активные входы, свежие сверху. Отозванные и истёкшие не приходят вовсе — всё, что в списке,
     * живое. Слэш на конце значим: без него 404.
     */
    suspend fun sessions(): ApiEnvelope<List<DeviceSessionDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "user/sessions/",
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(ListSerializer(DeviceSessionDto.serializer())),
                    text,
                )
            },
        )

    suspend fun revokeSession(id: String): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Delete,
            path = "user/sessions/${pathSegment(id)}",
            decode = { text ->
                ApiJson.decodeFromString(ApiEnvelope.serializer(String.serializer()), text)
            },
        )
}
