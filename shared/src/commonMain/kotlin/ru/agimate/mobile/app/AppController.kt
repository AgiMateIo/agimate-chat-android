package ru.agimate.mobile.app

import androidx.compose.ui.graphics.toArgb
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.auth.AuthProvider
import ru.agimate.mobile.core.auth.AuthRedirect
import ru.agimate.mobile.core.auth.AuthRepository
import ru.agimate.mobile.core.auth.OAuthRedirectConfig
import ru.agimate.mobile.core.auth.PendingLoginLost
import ru.agimate.mobile.core.auth.ProviderLinking
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.onboarding.OnboardingStore
import ru.agimate.mobile.core.platform.BrowserLauncher
import ru.agimate.mobile.core.push.PushChatTarget
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.core.ui.theme.DarkColors
import ru.agimate.mobile.core.ui.theme.LightColors
import ru.agimate.mobile.data.session.SessionManager
import ru.agimate.mobile.feature.login.LoginPhase
import ru.agimate.mobile.feature.login.LoginUiState
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Логика корня приложения без привязки к платформенному ViewModel: состояние сессии, вход через
 * браузер и отложенный переход по пушу.
 *
 * Живёт в области приложения, а не экрана: возврат из браузера и тап по уведомлению приходят в
 * Activity, когда нужного экрана может уже не быть. [scope] заменяет `viewModelScope`:
 * корень не переживает `ViewModelStore`, потому что он один на процесс.
 */
@SingleIn(AppScope::class)
class AppController @Inject constructor(
    private val sessionManager: SessionManager,
    private val authRepository: AuthRepository,
    private val linking: ProviderLinking,
    private val onboarding: OnboardingStore,
    private val browser: BrowserLauncher,
    private val redirectConfig: OAuthRedirectConfig,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    init {
        // Desktop-колбэк приходит не через ОС, а от loopback-listener'а платформы: тот уже
        // проверил path, state и Host, поэтому здесь остаётся разобрать URL как обычно.
        scope.launch {
            redirectConfig.callbacks.collect { onRedirect(it) }
        }
    }

    val session = sessionManager.state

    /** Рассказ о приложении уже прочитан или пропущен. */
    val onboardingSeen: StateFlow<Boolean> = onboarding.seen

    private val _login = MutableStateFlow(LoginUiState())
    val login: StateFlow<LoginUiState> = _login.asStateFlow()

    /**
     * Переписка, которую попросили открыть тапом по уведомлению.
     *
     * Держится до тех пор, пока навигация не готова её принять: пуш приходит и когда профиль ещё
     * грузится, и когда человек вообще не вошёл, — а переход возможен только внутри продукта.
     */
    private val _pendingChat = MutableStateFlow<PushChatTarget?>(null)
    val pendingChat: StateFlow<PushChatTarget?> = _pendingChat.asStateFlow()

    /**
     * Начать вход через провайдера: адрес уходит платформенному браузеру, а неудача запуска
     * возвращает экран входа с объяснением, что браузера нет.
     *
     * Подготовка адреса может упасть и до браузера — например, desktop не смог открыть
     * loopback-listener. Тогда экран возвращается в исходное состояние с сообщением, а не зависает
     * в ожидании.
     */
    fun beginLogin(provider: AuthProvider) {
        _login.value = LoginUiState(phase = LoginPhase.WaitingForBrowser)
        scope.launch {
            val url = try {
                authRepository.authorizationUri(provider)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onAuthStartFailed()
                return@launch
            }
            // Обе цветовые схемы красит фон текущей темы приложения — как прежние Custom Tabs в Activity.
            val opened = browser.open(
                url = url,
                toolbarColor = LightColors.background.toArgb(),
                darkToolbarColor = DarkColors.background.toArgb(),
            )
            if (!opened) onBrowserUnavailable()
        }
    }

    fun onBrowserUnavailable() {
        authRepository.abandonPendingLogin()
        _login.value = LoginUiState(
            phase = LoginPhase.Idle,
            message = uiText(Res.string.login_no_browser),
        )
    }

    private fun onAuthStartFailed() {
        authRepository.abandonPendingLogin()
        _login.value = LoginUiState(
            phase = LoginPhase.Idle,
            message = uiText(Res.string.login_start_failed),
        )
    }

    /**
     * Пришли из браузера. Вход и привязка возвращаются в один и тот же адрес, и различать их
     * приходится по параметру: `code` — это вход, `link_proof` — это привязка.
     *
     * `?error=` в обоих путях выглядит одинаково, поэтому решает, кто ушёл в браузер последним:
     * привязка знает, что круг за ней, а вход — что за ним.
     */
    fun onRedirect(url: String?) {
        // На Android loopback-адреса не принимаются вовсе: такой intent мог бы прислать кто угодно.
        // На desktop их принимает собственный listener, уже сверивший state.
        when (
            val redirect = AuthRedirect.parse(
                url,
                allowLoopback = redirectConfig.acceptsLoopbackRedirects,
            )
        ) {
            null -> Unit
            is AuthRedirect.Failed -> {
                if (linking.awaiting) {
                    linking.failed()
                } else {
                    authRepository.abandonPendingLogin()
                    _login.value = LoginUiState(
                        phase = LoginPhase.Idle,
                        message = uiText(Res.string.login_failed_retry),
                    )
                }
            }

            // Гасим доказательство сразу по возвращении, не дожидаясь действий человека: пять минут
            // его жизни отведены на дорогу от колбэка до запроса, а не на раздумья.
            is AuthRedirect.LinkProof -> linking.redeem(redirect.value, redirect.provider)

            is AuthRedirect.Code -> exchange(redirect.value)
        }
    }

    /**
     * Возврат в приложение. Профиль перечитывается всегда — одобрение может прийти в любой момент.
     *
     * Отдельно чиним «зависший вход»: проверка домена может не сработать, редирект уйдёт в браузер,
     * и кода приложение не увидит. Тогда человек просто закрывает вкладку и возвращается — и должен
     * увидеть экран входа с возможностью повторить, а не вечный спиннер.
     */
    fun onAppResumed() {
        sessionManager.refresh()
        // Вернулись без доказательства — значит вкладку закрыли. Молча: закрыть её человек решил
        // сам, и отчитываться ему об этом отказом незачем.
        if (linking.awaiting) linking.abandon()
        if (_login.value.phase == LoginPhase.WaitingForBrowser) {
            authRepository.abandonPendingLogin()
            _login.value = LoginUiState(
                phase = LoginPhase.Idle,
                message = uiText(Res.string.login_not_finished_retry),
            )
        }
    }

    fun onPushChat(target: PushChatTarget?) {
        if (target != null) _pendingChat.value = target
    }

    fun onPendingChatHandled() {
        _pendingChat.value = null
    }

    fun finishOnboarding() = onboarding.markSeen()

    fun replayOnboarding() = onboarding.replay()

    fun dismissLoginMessage() {
        _login.value = _login.value.copy(message = null)
    }

    fun signOut() {
        // Снятие подписки на пуши делает сама сессия: порядок «сначала пуши, потом логаут» —
        // её инвариант, а не знание экрана.
        scope.launch { sessionManager.signOut() }
    }

    private fun exchange(code: String) {
        _login.value = LoginUiState(phase = LoginPhase.Exchanging)
        scope.launch {
            val result = authRepository.exchangeCode(code)
            result.onSuccess {
                // Дальше состояние ведёт SessionManager: он подхватит появившиеся токены.
                _login.value = LoginUiState()
            }.onFailure { error ->
                _login.value = LoginUiState(
                    phase = LoginPhase.Idle,
                    message = when (error) {
                        // Своя формулировка: у потерянного verifier'а нет ничего, что стоило бы
                        // показать, кроме предложения начать заново.
                        is PendingLoginLost -> uiText(Res.string.login_lost)
                        else -> error.toApiException().text
                    },
                )
            }
        }
    }
}
