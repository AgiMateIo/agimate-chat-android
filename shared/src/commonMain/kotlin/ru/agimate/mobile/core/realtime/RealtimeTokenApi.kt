package ru.agimate.mobile.core.realtime

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.apiCall
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.unwrap

@Serializable
data class CentrifugoTokenDto(
    val connectionToken: String,
    val subscriptionToken: String,
    val channel: String,
    /** Брать из ответа, не зашивать. */
    val wsUrl: String,
)

@SingleIn(AppScope::class)
class RealtimeTokenApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {
    /** Токены на личный канал пользователя: `user:{userId}`. Одна подписка на всё приложение. */
    suspend fun userChannelToken(): CentrifugoTokenDto =
        apiCall {
            requestApi(
                client = client,
                method = HttpMethod.Post,
                path = "control/manage/centrifugo/token",
                decode = envelope(CentrifugoTokenDto.serializer()),
            )
        }.unwrap("токен личного канала")
}
