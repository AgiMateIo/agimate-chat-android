package ru.agimate.mobile.app

import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.auth.AuthApi
import ru.agimate.mobile.core.auth.AuthMethodsApi
import ru.agimate.mobile.core.auth.AuthProvider
import ru.agimate.mobile.core.auth.AuthRepository
import ru.agimate.mobile.core.auth.CurrentSession
import ru.agimate.mobile.core.auth.Pkce
import ru.agimate.mobile.core.auth.ProviderLinking
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.onboarding.OnboardingStore
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.BrowserLauncher
import ru.agimate.mobile.core.platform.DeviceInfo
import ru.agimate.mobile.core.platform.FileCache
import ru.agimate.mobile.core.push.NotificationPresenter
import ru.agimate.mobile.core.push.PushMessage
import ru.agimate.mobile.core.push.PushSubscriptions
import ru.agimate.mobile.core.push.PushTransport
import ru.agimate.mobile.core.push.SettingsPushRegistrationLog
import ru.agimate.mobile.core.realtime.RealtimeClient
import ru.agimate.mobile.core.realtime.RealtimeUrl
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.session.SessionManager
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.files.AttachmentUploader
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.push.PushApi
import ru.agimate.mobile.data.user.UserApi
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import ru.agimate.mobile.feature.login.LoginPhase
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.testing.FakeCrypto
import ru.agimate.mobile.testing.FakeOAuthRedirectConfig
import ru.agimate.mobile.testing.FakeRealtimeTransportFactory
import ru.agimate.mobile.testing.FakeSecretCipher
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.MutableNetworkMonitor
import ru.agimate.mobile.testing.RecordingLogger

/**
 * Корень приложения поверх настоящих общих классов и фейкового платформенного окружения:
 * loopback-колбэк доставляется через `OAuthRedirectConfig.callbacks`, а браузер и круг возврата
 * живы настолько, насколько их видно тесту.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppControllerTest {

    private val config = AppConfig(
        debug = false,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://agimate.io",
        allowOriginOverride = false,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "test",
    )

    private val device = object : DeviceInfo {
        override val name: String = "Desktop"
    }

    private class Harness(
        val controller: AppController,
        val redirectConfig: FakeOAuthRedirectConfig,
        val browser: RecordingBrowserLauncher,
    )

    private fun TestScope.harness(
        redirectConfig: FakeOAuthRedirectConfig =
            FakeOAuthRedirectConfig(acceptsLoopbackRedirects = true),
        browser: RecordingBrowserLauncher = RecordingBrowserLauncher(),
    ): Harness {
        val clock = TokenRefresher.Clock { 1_000_000L }
        val settings = InMemorySettingsStore()
        val tokenStore = FakeTokenStore(null)
        val http = mockClient({ status(404) })
        val origins = OriginProvider(InMemorySettingsStore(), config)
        val authApi = AuthApi(http)
        val authRepository = AuthRepository(
            api = authApi,
            store = tokenStore,
            origins = origins,
            pkce = Pkce(FakeCrypto()),
            device = device,
            clock = clock,
            redirectConfig = redirectConfig,
        )
        val refresher = TokenRefresher(store = tokenStore, api = { authApi }, clock = clock)
        val realtime = RealtimeClient(
            repository = WebchatRepository(WebchatApi(http)),
            urls = RealtimeUrl(origins, config),
            network = MutableNetworkMonitor(),
            transportFactory = FakeRealtimeTransportFactory(),
            scope = backgroundScope,
            config = config,
            logger = RecordingLogger(),
        )
        val currentSession = CurrentSession(tokenStore, backgroundScope)
        val push = PushSubscriptions(
            transport = SilentPushTransport,
            api = PushApi(http),
            registrations = SettingsPushRegistrationLog(InMemorySettingsStore()),
            session = currentSession,
            scope = backgroundScope,
            config = config,
            logger = RecordingLogger(),
            clock = clock,
        )
        val drafts = DraftStore(
            settings = settings,
            cipher = FakeSecretCipher(),
            uploader = AttachmentUploader(FilesRepository(FilesApi(http))),
            scope = backgroundScope,
        )
        val sessionManager = SessionManager(
            tokenStore = tokenStore,
            refresher = refresher,
            userApi = UserApi(http),
            authRepository = authRepository,
            realtime = realtime,
            currentSession = currentSession,
            push = push,
            notifications = NoopNotificationPresenter,
            drafts = drafts,
            files = NoopFileCache,
            scope = backgroundScope,
        )
        val linking = ProviderLinking(
            settings = settings,
            repository = authRepository,
            api = AuthMethodsApi(http),
            scope = backgroundScope,
            clock = clock,
        )
        val controller = AppController(
            sessionManager = sessionManager,
            authRepository = authRepository,
            linking = linking,
            onboarding = OnboardingStore(settings),
            browser = browser,
            scope = backgroundScope,
            redirectConfig = redirectConfig,
        )
        return Harness(controller, redirectConfig, browser)
    }

    @Test
    fun `callback from redirect config is delivered to onRedirect`() = runTest {
        val h = harness()

        h.redirectConfig.deliver("http://127.0.0.1:41234/callback?state=abc&error=denied")
        runCurrent()

        assertEquals(LoginPhase.Idle, h.controller.login.value.phase)
        assertEquals(uiText(Res.string.login_failed_retry), h.controller.login.value.message)
        assertTrue(h.redirectConfig.closed >= 1)
    }

    @Test
    fun `beginLogin opens browser with the round redirect and waits`() = runTest {
        val redirect = "http://127.0.0.1:41234/callback?state=abc"
        val h = harness(
            redirectConfig = FakeOAuthRedirectConfig(
                redirect = redirect,
                acceptsLoopbackRedirects = true,
            ),
        )

        h.controller.beginLogin(AuthProvider.GOOGLE)
        runCurrent()

        val opened = Url(h.browser.opened.single())
        assertEquals(redirect, opened.parameters["redirect_to"])
        assertEquals(listOf(redirect), h.redirectConfig.opened)
        assertEquals(LoginPhase.WaitingForBrowser, h.controller.login.value.phase)
    }

    @Test
    fun `beginLogin failure closes the round and reports start failure`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(acceptsLoopbackRedirects = true)
        redirectConfig.openError = IllegalStateException("bind failed")
        val h = harness(redirectConfig = redirectConfig)

        h.controller.beginLogin(AuthProvider.GOOGLE)
        runCurrent()

        assertTrue(redirectConfig.closed >= 1)
        assertEquals(LoginPhase.Idle, h.controller.login.value.phase)
        assertEquals(uiText(Res.string.login_start_failed), h.controller.login.value.message)
        assertTrue(h.browser.opened.isEmpty())
    }

    @Test
    fun `browser failure closes the round and reports no browser`() = runTest {
        val browser = RecordingBrowserLauncher(succeeds = false)
        val h = harness(browser = browser)

        h.controller.beginLogin(AuthProvider.YANDEX)
        runCurrent()

        assertTrue(h.redirectConfig.closed >= 1)
        assertEquals(uiText(Res.string.login_no_browser), h.controller.login.value.message)
        assertEquals(LoginPhase.Idle, h.controller.login.value.phase)
    }

    @Test
    fun `app resume abandons waiting login and closes the round`() = runTest {
        val h = harness()
        h.controller.beginLogin(AuthProvider.GOOGLE)
        runCurrent()
        assertEquals(LoginPhase.WaitingForBrowser, h.controller.login.value.phase)
        val closedBefore = h.redirectConfig.closed

        h.controller.onAppResumed()
        runCurrent()

        assertTrue(h.redirectConfig.closed > closedBefore)
        assertEquals(uiText(Res.string.login_not_finished_retry), h.controller.login.value.message)
        assertEquals(LoginPhase.Idle, h.controller.login.value.phase)
    }
}

private class RecordingBrowserLauncher(
    var succeeds: Boolean = true,
) : BrowserLauncher {
    val opened = mutableListOf<String>()

    override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
        opened += url
        return succeeds
    }
}

private object SilentPushTransport : PushTransport {
    override val configured: Boolean = false

    override fun start(
        onMessage: (PushMessage) -> Unit,
        onToken: (provider: String, token: String) -> Unit,
    ) = Unit

    override suspend fun tokens(): Map<String, String> = emptyMap()

    override suspend fun dropTokens(tokens: Map<String, String>) = Unit
}

private object NoopNotificationPresenter : NotificationPresenter {
    override suspend fun ensureChannel() = Unit

    override suspend fun show(message: PushMessage) = Unit

    override fun cancel(sessionId: String) = Unit

    override fun cancelAll() = Unit

    override fun areNotificationsEnabled(): Boolean = true
}

private object NoopFileCache : FileCache {
    override fun clear() = Unit
}
