package ru.agimate.mobile.core.auth

import io.ktor.http.Url
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext

/**
 * Исход системной веб-сессии входа: либо возврат по `agimate://auth`, либо отмена/ошибка.
 *
 * Тип публичный, как и [IosAuthSession]: он пересекает границу конструктора координатора и
 * тестовых фейков.
 */
sealed interface IosAuthSessionOutcome {
    data class Callback(val url: String) : IosAuthSessionOutcome
    data object Cancelled : IosAuthSessionOutcome
    data class Failed(val message: String) : IosAuthSessionOutcome
}

/**
 * Обёртка над системной веб-сессией входа (`ASWebAuthenticationSession` на iOS).
 *
 * `start` вызывается координатором на main-диспетчере и обязан синхронно сообщить, удалось ли
 * реально открыть сессию: `true` — сессия запущена и completion будет вызван; `false` — не
 * стартовала (нет окна/сессии, неверные аргументы), completion не придёт. Колбэк может прийти на
 * произвольном потоке.
 */
interface IosAuthSession {
    fun start(url: String, callbackScheme: String, onComplete: (IosAuthSessionOutcome) -> Unit): Boolean
    fun cancel()
}

/**
 * Можно ли открывать адрес как провайдерский вход iOS-сессии: это должен быть адрес старта
 * OAuth2 строго на настроенном user API ([expectedUserBase], например `https://api.agimate.io/user`)
 * и ровно с одним `redirect_to == AuthConfig.schemeRedirect`.
 *
 * Сверяются схема (только `https`, либо `http` при ожидаемом `http` и [allowInsecure]), хост
 * (без учёта регистра), эффективный порт (с нормализацией 443/80), путь
 * `<expectedUserBase>/oauth2/authorization/<провайдер>` с одним непустым сегментом провайдера
 * `[A-Za-z0-9_-]+` (без лишних `/`, `..` и percent-экранирования) и ровно один `redirect_to`.
 *
 * Зачем так узко: `ASWebAuthenticationSession` перехватывает возврат на `agimate://auth` и отдаёт
 * его приложению. Если вооружить сессию на чужой origin, недоверенная страница вью могла бы
 * открыть `https://evil.example/...?redirect_to=agimate://auth` и затем вернуть выбранный ею
 * колбэк. Единственный признак входа — точный `redirect_to`, который кладут
 * `AuthRepository.authorizationUri`/`linkingUri`; dev-конфиг с `http://localhost:8000/user`
 * работает только при `allowInsecure = config.allowOriginOverride`.
 */
fun isIosOAuthUrl(url: String, allowInsecure: Boolean, expectedUserBase: String): Boolean {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return false
    val expected = runCatching { Url(expectedUserBase) }.getOrNull() ?: return false

    val expectedScheme = expected.protocol.name.lowercase()
    val parsedScheme = parsed.protocol.name.lowercase()
    val schemeAllowed = when (expectedScheme) {
        "https" -> parsedScheme == "https"
        "http" -> parsedScheme == "http" && allowInsecure
        else -> false
    }
    if (!schemeAllowed) return false
    if (expected.host.isEmpty() || parsed.host.isBlank()) return false
    if (!parsed.host.equals(expected.host, ignoreCase = true)) return false
    if (effectivePort(parsed) != effectivePort(expected)) return false

    val prefix = "${expected.encodedPath.trimEnd('/')}/oauth2/authorization/"
    if (!parsed.encodedPath.startsWith(prefix)) return false
    val provider = parsed.encodedPath.substring(prefix.length)
    if (!PROVIDER_SEGMENT.matches(provider)) return false

    return parsed.parameters.getAll("redirect_to") == listOf(AuthConfig.schemeRedirect)
}

private fun effectivePort(url: Url): Int =
    url.specifiedPort.takeIf { it > 0 } ?: url.protocol.defaultPort

private val PROVIDER_SEGMENT = Regex("[A-Za-z0-9_-]+")

/**
 * iOS-сторона возврата провайдерского входа: круг живёт вокруг одной `ASWebAuthenticationSession`.
 *
 * В отличие от Android, где колбэк приходит через ОС в `AppHost.onDeepLink`, на iOS возврат
 * `agimate://auth` перехватывает сама веб-сессия и отдаёт его своим completion'ом. Поэтому
 * координатор держит текущий [Round] и сверяет его по идентичности: запоздалый или отменённый
 * колбэк прошлого круга не должен завершить новый круг и затереть его состояние.
 *
 * Колбэк приходит на произвольном потоке; [callbacks] — буферизованный канал, в который
 * координатор только кладёт URL через `trySend`.
 */
class IosOAuthCoordinator(
    private val sessionFactory: () -> IosAuthSession,
    private val mainDispatcher: CoroutineDispatcher,
    private val allowInsecure: Boolean,
) : OAuthRedirectConfig {

    private val lock = SynchronizedObject()
    private var currentRound: Round? = null
    private val callbackChannel = Channel<String>(Channel.BUFFERED)

    override val callbacks: Flow<String> = callbackChannel.receiveAsFlow()

    /** iOS-сессия перехватывает только схему, loopback-адреса возврата не принимаются. */
    override val acceptsLoopbackRedirects: Boolean = false

    override suspend fun openRound(): String {
        closeRound()
        drainCallbacks()
        return AuthConfig.schemeRedirect
    }

    override fun closeRound() {
        val session = synchronized(lock) {
            val round = currentRound
            currentRound = null
            round?.session
        } ?: return
        // cancel вне лока: отмена может синхронно вызвать completion, который возьмёт тот же лок.
        session.cancel()
    }

    /**
     * Запустить системную веб-сессию для адреса провайдерского входа.
     *
     * Адрес повторно проверяется [isIosOAuthUrl] против [allowInsecure] и [expectedUserBase] —
     * сессия вооружается только на настроенный user API и путь
     * `<expectedUserBase>/oauth2/authorization/<провайдер>`.
     *
     * Переходит на [mainDispatcher]: `ASWebAuthenticationSession.start` должен идти с main-потока,
     * а возврат `true` возможен только после реального `session.start()`. `false` — адрес не
     * является входом, сессия не стартовала или запуск не удался (тогда `callbacks` пуст).
     */
    suspend fun startAuth(url: String, expectedUserBase: String): Boolean = withContext(mainDispatcher) {
        if (!isIosOAuthUrl(url, allowInsecure, expectedUserBase)) return@withContext false
        closeRound()
        drainCallbacks()

        val session = sessionFactory()
        val round = Round(session)
        synchronized(lock) { currentRound = round }

        val started = session.start(url, CALLBACK_SCHEME) { outcome ->
            onSessionOutcome(round, outcome)
        }
        if (!started) {
            synchronized(lock) {
                if (currentRound === round) currentRound = null
            }
            false
        } else {
            // Если completion пришёл синхронно внутри start, он уже сам освободил round;
            // не перезаписываем состояние после успешного старта.
            true
        }
    }

    private fun onSessionOutcome(round: Round, outcome: IosAuthSessionOutcome) {
        val callback = callbackFor(outcome)
        // Проверка круга и постановка колбэка в очередь — в одном критическом блоке: либо
        // trySend происходит до захвата лока `closeRound`/`startAuth`, и тогда `drainCallbacks`
        // нового круга его удалит, либо после — и тогда `currentRound !== round`, отправки нет.
        // Stale-колбэк отменённой/прошлой сессии не трогает новый круг и его callbacks.
        synchronized(lock) {
            if (currentRound === round) {
                currentRound = null
                callbackChannel.trySend(callback)
            }
        }
    }

    private fun callbackFor(outcome: IosAuthSessionOutcome): String = when (outcome) {
        is IosAuthSessionOutcome.Callback -> if (isValidCallbackUrl(outcome.url)) {
            outcome.url
        } else {
            ERROR_UNAVAILABLE
        }

        IosAuthSessionOutcome.Cancelled -> "${AuthConfig.schemeRedirect}?error=cancelled"

        is IosAuthSessionOutcome.Failed -> ERROR_UNAVAILABLE
    }

    private fun isValidCallbackUrl(url: String): Boolean {
        val parsed = runCatching { Url(url) }.getOrNull() ?: return false
        return parsed.protocol.name == AuthConfig.SCHEME_REDIRECT_SCHEME &&
            parsed.host == AuthConfig.SCHEME_REDIRECT_HOST
    }

    /** Убирает недоставленные колбэки прошлого круга, чтобы они не всплыли в новом. */
    private fun drainCallbacks() {
        while (callbackChannel.tryReceive().isSuccess) {
            // намеренно пусто: старые URL больше не относятся ни к одному ожидающему кругу
        }
    }

    private class Round(val session: IosAuthSession)

    private companion object {
        const val CALLBACK_SCHEME = "agimate"
        val ERROR_UNAVAILABLE = "${AuthConfig.schemeRedirect}?error=unavailable"
    }
}
