package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.InstantSerializer
import ru.agimate.mobile.core.network.requestApi
import kotlin.time.Instant
import ru.agimate.mobile.core.network.pathSegment

/**
 * Одна запись экрана «способы входа»: либо провайдер, либо пароль.
 *
 * @param provider у пароля `null` — это и отличает запись пароля от записи провайдера.
 * @param title название способа от сервера. Показывается только тогда, когда провайдер приложению
 *              незнаком: у известных название берётся из ресурсов, потому что «Яндекс» и «Yandex» —
 *              это одна компания на двух языках.
 * @param email  адрес, который называет провайдер. Бывает `null`: привязанный вручную провайдер
 *               вправе адреса не сообщать, и это не ошибка.
 * @param addedAt когда способ появился; у пароля — когда его последний раз задавали.
 */
@Serializable
data class LoginMethodDto(
    val kind: String? = null,
    val provider: String? = null,
    val title: String? = null,
    val email: String? = null,
    @Serializable(with = InstantSerializer::class)
    val addedAt: Instant? = null,
)

@Serializable
data class LinkProofRequest(val proof: String)

/** @param outcome `LINKED`, `ALREADY_YOURS`, `TAKEN` или `PROVIDER_OCCUPIED`. */
@Serializable
data class LinkProviderDto(
    val provider: String? = null,
    val outcome: String? = null,
)

@Serializable
data class ChangePasswordRequest(
    val currentPassword: String,
    val newPassword: String,
)

/**
 * Способы попасть в аккаунт: перечислить, добавить, убрать. Ходит с `Authorization` — в отличие от
 * [AuthApi], который токенов ещё не имеет либо получает их сам.
 *
 * Регистр провайдера в путях разный, и это не опечатка: в круг к провайдеру он едет строчными
 * (идентификатор регистрации у самого провайдера), а в отвязке — заглавными (значение
 * перечисления). См. [AuthProvider.code] против [AuthProvider.name].
 */
@SingleIn(AppScope::class)
class AuthMethodsApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /** Слэш на конце значим: без него 404. */
    suspend fun methods(): ApiEnvelope<List<LoginMethodDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "user/auth/methods/",
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(ListSerializer(LoginMethodDto.serializer())),
                    text,
                )
            },
        )

    /**
     * Второй шаг привязки: доказательство из редиректа меняется на связь с **этим** аккаунтом.
     *
     * Аккаунт называет заголовок `Authorization`, а не доказательство, — в этом весь смысл двух
     * шагов: перейти по адресу браузер может заставить чужая страница, а послать заголовок — нет.
     *
     * Отказы по существу (`TAKEN`, `PROVIDER_OCCUPIED`) приходят с кодом 200: с запросом всё в
     * порядке, различать их надо по `outcome`. 403 — доказательство просрочено, потрачено или
     * подделано.
     */
    suspend fun link(body: LinkProofRequest): ApiEnvelope<LinkProviderDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/methods/link",
            body = ApiJson.encodeToString(LinkProofRequest.serializer(), body),
            decode = { text ->
                ApiJson.decodeFromString(ApiEnvelope.serializer(LinkProviderDto.serializer()), text)
            },
        )

    /** Провайдер здесь **заглавными**: это значение перечисления, а не имя регистрации. */
    suspend fun unlinkProvider(provider: String): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Delete,
            path = "user/auth/methods/oauth/${pathSegment(provider)}",
            decode = stringEnvelope,
        )

    suspend fun removePassword(): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Delete,
            path = "user/auth/methods/password",
            decode = stringEnvelope,
        )

    /**
     * Смена пароля гасит все **остальные** сессии, текущая переживает: знание текущего пароля не
     * повод считать аккаунт захваченным и заново входить на всех устройствах.
     */
    suspend fun changePassword(body: ChangePasswordRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/password/change",
            body = ApiJson.encodeToString(ChangePasswordRequest.serializer(), body),
            decode = stringEnvelope,
        )

    private val stringEnvelope: (String) -> ApiEnvelope<String> = { text ->
        ApiJson.decodeFromString(ApiEnvelope.serializer(String.serializer()), text)
    }
}
