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
 * Можно ли открывать адрес как провайдерский вход iOS-сессии: только `https` (или `http` при
 * [allowInsecure]) с точным `redirect_to == AuthConfig.schemeRedirect`.
 *
 * Единственный признак входа — точный `redirect_to`, который кладут
 * `AuthRepository.authorizationUri`/`linkingUri`: `ASWebAuthenticationSession` перехватывает только
 * возврат на схему `agimate`, поэтому любой другой возврат (App Link, desktop loopback) сессией
 * не перехватится и должен идти обычным браузером. Dev-конфиг с `http://localhost:8000` работает
 * только при `allowInsecure = config.allowOriginOverride`.
 */
fun isIosOAuthUrl(url: String, allowInsecure: Boolean = false): Boolean {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return false
    val scheme = parsed.protocol.name
    val schemeAllowed = scheme == "https" || (allowInsecure && scheme == "http")
    if (!schemeAllowed) return false
    return parsed.parameters["redirect_to"] == AuthConfig.schemeRedirect
}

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
     * Переходит на [mainDispatcher]: `ASWebAuthenticationSession.start` должен идти с main-потока,
     * а возврат `true` возможен только после реального `session.start()`. `false` — адрес не
     * является входом, сессия не стартовала или запуск не удался (тогда `callbacks` пуст).
     */
    suspend fun startAuth(url: String): Boolean = withContext(mainDispatcher) {
        if (!isIosOAuthUrl(url, allowInsecure)) return@withContext false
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
