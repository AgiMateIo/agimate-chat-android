package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.PlainClient
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.requestRaw

/** Приложение всегда представляется так: от этого зависит, где приедет refresh — в теле или в cookie. */
private const val NATIVE = "NATIVE"

@Serializable
data class NativeTokenRequest(
    val code: String,
    val codeVerifier: String,
    val redirectUri: String,
    val deviceName: String?,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PasswordLoginRequest(
    val email: String,
    val password: String,
    val deviceName: String?,
    /**
     * `@EncodeDefault` здесь обязателен, и это не украшение: общий `Json` собран с
     * `encodeDefaults = false`, поле со значением по умолчанию в тело не попало бы вовсе, а
     * молчание сервер читает как `WEB`. Тогда refresh уехал бы в cookie, которой у приложения нет,
     * и вход закончился бы парой без второй половины.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val client: String = NATIVE,
)

@Serializable
data class RegisterRequest(
    val email: String,
    val displayName: String? = null,
    val ref: String? = null,
)

/** Одна форма на два письма: повторное подтверждение и ссылка на пароль. */
@Serializable
data class EmailRequest(val email: String)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class LogoutRequest(val refreshToken: String)

@Serializable
data class AuthResponseDto(
    val accessToken: String,
    val refreshTokenId: String? = null,
    val refreshToken: String,
    /**
     * Секунды жизни access-токена. Срок берётся отсюда, а не из константы: он меняется на сервере
     * без предупреждения клиентов — в августе 2026 уже уехал с суток на час.
     */
    val expiresIn: Int = 0,
    val sessionId: String,
)

/**
 * Всё, что выдаёт токены, плюс письма, которые ничего не выдают. Ходит отдельным HTTP-клиентом —
 * без `Authorization` и без плагина авторизации: иначе 401 на обновлении утащил бы обновление в
 * рекурсию, а вход по паролю получил бы к своему 401 бессмысленный круг обновления.
 */
@SingleIn(AppScope::class)
class AuthApi @Inject constructor(
    @param:PlainClient private val client: HttpClient,
) {

    /**
     * Код живёт 60 секунд и гасится первым обменом. Второй обмен тем же кодом не просто отказ — он
     * **отзывает сессию**, которую выдал первый. Поэтому вызов не повторяется вслепую при сетевой
     * ошибке: если ответ не дошёл, безопаснее начать вход заново.
     */
    suspend fun exchangeCode(body: NativeTokenRequest): ApiEnvelope<AuthResponseDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/oauth2/native/token",
            body = ApiJson.encodeToString(NativeTokenRequest.serializer(), body),
            decode = authEnvelope,
        )

    /**
     * Вход по паролю. Неизвестный адрес и неверный пароль дают одинаковый 401 — и одинаковый по
     * времени ответа; различать их на экране нечем и не нужно. 429 — десять неудач по одному ящику
     * за четверть часа, срок повтора сервер называет в тексте.
     */
    suspend fun login(body: PasswordLoginRequest): ApiEnvelope<AuthResponseDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/login",
            body = ApiJson.encodeToString(PasswordLoginRequest.serializer(), body),
            decode = authEnvelope,
        )

    /**
     * Заявка на регистрацию. Пароля здесь нет: его называет тот, кто откроет письмо, — иначе
     * посторонний заводил бы чужой адрес с известным ему паролем.
     *
     * Ответ одинаков всегда: адрес свободен, занят или ему уже слали пять писем за час. Это и есть
     * проверялка «кто здесь зарегистрирован», и отвечать на неё по существу нельзя.
     */
    suspend fun register(body: RegisterRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/register",
            body = ApiJson.encodeToString(RegisterRequest.serializer(), body),
            decode = stringEnvelope,
        )

    suspend fun resendConfirmation(body: EmailRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/register/resend",
            body = ApiJson.encodeToString(EmailRequest.serializer(), body),
            decode = stringEnvelope,
        )

    /** Она же «добавить пароль»: письмо одно и то же, отличается только точка входа на экране. */
    suspend fun forgotPassword(body: EmailRequest): ApiEnvelope<String> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "user/auth/password/forgot",
            body = ApiJson.encodeToString(EmailRequest.serializer(), body),
            decode = stringEnvelope,
        )

    /**
     * Ответ нужен со статусом: 409 и 403 значат разное и обрабатываются по-разному. Тело
     * разбирается только у 200; у остальных статусов своя форма ошибки и оно `null`.
     */
    suspend fun refresh(refreshToken: String): RefreshResult {
        val raw = requestRaw(
            client = client,
            method = HttpMethod.Post,
            path = "user/oauth2/refresh",
            body = ApiJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken)),
        )
        val body = if (raw.status == 200) {
            ApiJson.decodeFromString(ApiEnvelope.serializer(AuthResponseDto.serializer()), raw.body)
        } else {
            null
        }
        return RefreshResult(raw.status, body)
    }

    /**
     * Отзывает строку сессии на сервере — токен перестаёт работать везде, а не только здесь.
     * Отказ сервера не исключение: локальную очистку делает вызывающий в любом случае.
     */
    suspend fun logout(body: LogoutRequest): ApiEnvelope<String> {
        val raw = requestRaw(
            client = client,
            method = HttpMethod.Post,
            path = "user/oauth2/logout",
            body = ApiJson.encodeToString(LogoutRequest.serializer(), body),
        )
        return if (raw.status in 200..299 && raw.body.isNotBlank()) {
            ApiJson.decodeFromString(ApiEnvelope.serializer(String.serializer()), raw.body)
        } else {
            // 204/205 и пустой 2xx-ответ — штатный успех без тела (как у Retrofit Response).
            ApiEnvelope(null)
        }
    }

    private val authEnvelope: (String) -> ApiEnvelope<AuthResponseDto> = { text ->
        ApiJson.decodeFromString(ApiEnvelope.serializer(AuthResponseDto.serializer()), text)
    }

    private val stringEnvelope: (String) -> ApiEnvelope<String> = { text ->
        ApiJson.decodeFromString(ApiEnvelope.serializer(String.serializer()), text)
    }
}
