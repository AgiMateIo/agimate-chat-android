package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.apiCall
import ru.agimate.mobile.core.network.unwrap
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.DeviceInfo

/**
 * Три пути внутрь: провайдер через браузер, пароль и письмо, заводящее пароль.
 *
 * Провайдерский путь — authorization code flow с PKCE, где сервером авторизации выступает наш же
 * бэкенд. Веб держит refresh в httpOnly-cookie; приложению так нельзя — у внешнего браузера свой
 * cookie jar, до которого HTTP-клиент приложения не дотягивается. Поэтому вход заканчивается
 * одноразовым кодом в редиректе, который приложение меняет на пару токенов в теле ответа.
 *
 * Путь по паролю проще ровно потому, что браузера в нём нет: одна форма, один запрос, та же пара
 * токенов в ответе.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
class AuthRepository @Inject constructor(
    private val api: AuthApi,
    private val store: TokenStore,
    private val origins: OriginProvider,
    private val config: AppConfig,
    private val pkce: Pkce,
    private val device: DeviceInfo,
    private val clock: TokenRefresher.Clock,
) {
    /**
     * Verifier живёт в памяти процесса на время входа: он существует минуты и переживать вход не
     * должен. Плата — если систему прижмёт по памяти и процесс убьют, пока открыт браузер, вход
     * придётся начать заново; [PendingLoginLost] описывает ровно этот случай.
     */
    private val pendingVerifier = AtomicReference<String?>(null)

    /** Адрес, который открываем в Custom Tabs. */
    fun authorizationUri(provider: AuthProvider, referralCode: String? = null): String {
        val verifier = pkce.createVerifier()
        pendingVerifier.store(verifier)

        return authorizationUri(provider) {
            parameters.append("code_challenge", pkce.challengeOf(verifier))
            referralCode?.takeIf { it.isNotBlank() }
                ?.let { parameters.append("ref", it) }
        }
    }

    /**
     * Тот же круг, прочитанный как привязка: `link=1` — ровно эта строка, иначе сервер поймёт его
     * как обычный вход и заведёт второй аккаунт вместо второй двери в этот.
     *
     * PKCE здесь не нужен и не бывает: круг не выдаёт ни кода, ни токенов — только доказательство,
     * которое без `Authorization` владельца не обменивается ни на что.
     */
    fun linkingUri(provider: AuthProvider): String = authorizationUri(provider) {
        parameters.append("link", "1")
    }

    private fun authorizationUri(
        provider: AuthProvider,
        extras: URLBuilder.() -> Unit,
    ): String = URLBuilder(origins.userBase).apply {
        appendPathSegments("oauth2", "authorization", provider.code)
        parameters.append("redirect_to", AuthConfig.redirectUri(config.useAppLink))
        extras()
    }.buildString()

    fun abandonPendingLogin() {
        pendingVerifier.store(null)
    }

    /**
     * Обмен кода на токены. Verifier забирается ровно один раз: повторный обмен тем же кодом не
     * просто отказ — он **отзывает сессию**, которую выдал первый обмен. Поэтому запрос не
     * повторяется вслепую при сетевой ошибке: если ответ не дошёл, безопаснее начать вход заново.
     */
    suspend fun exchangeCode(code: String): Result<Unit> {
        val verifier = pendingVerifier.exchange(null)
            ?: return Result.failure(PendingLoginLost())

        return runCatching {
            val response = apiCall {
                api.exchangeCode(
                    NativeTokenRequest(
                        code = code,
                        codeVerifier = verifier,
                        // Тот же адрес, что был в redirect_to при старте: несовпадение даёт 403.
                        redirectUri = AuthConfig.redirectUri(config.useAppLink),
                        deviceName = device.name,
                    )
                )
            }.unwrap("обмен кода на токены")

            keep(response)
        }
    }

    /**
     * Вход по паролю. Неизвестный адрес и неверный пароль приходят одинаковым 401 — различать их
     * на экране нечем, и пробовать не надо: разный текст на два случая и был бы той самой
     * проверялкой, кто здесь зарегистрирован.
     */
    suspend fun signIn(email: String, password: String): Result<Unit> = runCatching {
        val response = apiCall {
            api.login(
                PasswordLoginRequest(
                    email = email.trim(),
                    password = password,
                    deviceName = device.name,
                )
            )
        }.unwrap("вход по паролю")

        keep(response)
    }

    /**
     * Заявка на регистрацию: аккаунта после неё ещё нет, есть письмо. Пароль назовёт тот, кто
     * письмо откроет, — и потому вход в приложение продолжится уже обычной формой входа.
     */
    suspend fun register(email: String, displayName: String?): Result<Unit> = runCatching {
        apiCall {
            api.register(
                RegisterRequest(
                    email = email.trim(),
                    displayName = displayName?.trim()?.takeIf { it.isNotBlank() },
                )
            )
        }
        Unit
    }

    suspend fun resendConfirmation(email: String): Result<Unit> = runCatching {
        apiCall { api.resendConfirmation(EmailRequest(email.trim())) }
        Unit
    }

    /**
     * Письмо со ссылкой на пароль. Одна операция на два случая: «забыли пароль» на входе и
     * «добавить пароль» в способах входа шлют ровно это.
     */
    suspend fun requestPasswordLetter(email: String): Result<Unit> = runCatching {
        apiCall { api.forgotPassword(EmailRequest(email.trim())) }
        Unit
    }

    /**
     * Логаут отзывает строку сессии на сервере — токен перестаёт работать везде, а не только на
     * этом устройстве. Локальную очистку делаем в любом случае: если сеть подвела, держать у себя
     * токены незачем.
     */
    suspend fun logout() {
        val tokens = store.load()
        if (tokens != null) {
            runCatching { api.logout(LogoutRequest(tokens.refreshToken)) }
        }
        store.clear()
    }

    /** Момент обновления считается от `expiresIn` ответа, а не от константы в коде. */
    private fun keep(response: AuthResponseDto) {
        store.save(response.toTokens(clock.nowMillis()))
    }
}

/**
 * Код приехал, а verifier'а нет: процесс перезапустили, пока был открыт браузер.
 *
 * Текста для человека здесь нет намеренно — его подбирает экран входа: этот класс про то, что
 * случилось, а не про то, как об этом сказать.
 */
class PendingLoginLost : Exception("pending login lost")
