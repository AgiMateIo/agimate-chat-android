package ru.agimate.mobile.data.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.requestApi

/**
 * @param provider как транспорт называет себя сам: `rustore`, `firebase` или `hms`. Каналов у
 *   устройства может быть несколько, и сервер должен знать, куда отправлять.
 */
@Serializable
data class PushSubscriptionRequest(
    val provider: String,
    val token: String,
)

@Serializable
data class PushUnsubscribeRequest(
    val token: String,
)

/**
 * Подписка на пуши принадлежит **входу**, а не пользователю: сессию сервер берёт из access-токена
 * (claim `asid`), поэтому передавать её не нужно. Отсюда же главное следствие — после каждого входа
 * подписку надо регистрировать заново: со старой сессией её уже удалили.
 */
@SingleIn(AppScope::class)
class PushApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /** Идемпотентно: повторная регистрация того же токена — продление, а не второе устройство. */
    suspend fun subscribe(body: PushSubscriptionRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Put,
            path = "user/push/subscriptions",
            body = ApiJson.encodeToString(PushSubscriptionRequest.serializer(), body),
            decode = stringEnvelope,
        )

    /**
     * Токен едет телом, а не в query: query оседает в логах прокси, а токен — это право слать
     * уведомления на устройство.
     */
    suspend fun unsubscribe(body: PushUnsubscribeRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Delete,
            path = "user/push/subscriptions",
            body = ApiJson.encodeToString(PushUnsubscribeRequest.serializer(), body),
            decode = stringEnvelope,
        )

    private val stringEnvelope: (String) -> ApiEnvelope<String> = { text ->
        ApiJson.decodeFromString(ApiEnvelope.serializer(String.serializer()), text)
    }
}
