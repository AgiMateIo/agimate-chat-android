package ru.agimate.mobile.feature.authmethods

import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.login_start_failed
import ru.agimate.mobile.testing.FakeCrypto
import ru.agimate.mobile.testing.FakeOAuthRedirectConfig
import ru.agimate.mobile.testing.FakeRealtimeTransportFactory
import ru.agimate.mobile.testing.FakeSecretCipher
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.MutableNetworkMonitor
import ru.agimate.mobile.testing.RecordingLogger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Экран способов входа: сбой старта круга привязки обязан выйти из ожидания и показать ошибку, а не
 * оставить кнопку в вечном «привязываем».
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthMethodsViewModelTest {

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class RecordingBrowser : BrowserLauncher {
        val opened = mutableListOf<String>()

        override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
            opened += url
            return true
        }
    }

    private fun TestScope.buildViewModel(
        redirectConfig: FakeOAuthRedirectConfig,
        settings: InMemorySettingsStore,
        browser: BrowserLauncher,
    ): Pair<AuthMethodsViewModel, ProviderLinking> {
        val config = AppConfig(
            debug = false,
            apiOrigin = "https://api.agimate.io",
            siteOrigin = "https://agimate.io",
            allowOriginOverride = false,
            useAppLink = false,
            rustoreProjectId = "",
            appVersionName = "test",
        )
        val clock = TokenRefresher.Clock { 1_000_000L }
        val tokenStore = FakeTokenStore(null)
        val http: HttpClient = mockClient({ status(404) })
        val origins = OriginProvider(InMemorySettingsStore(), config)
        val authApi = AuthApi(http)
        val authRepository = AuthRepository(
            api = authApi,
            store = tokenStore,
            origins = origins,
            pkce = Pkce(FakeCrypto()),
            device = object : DeviceInfo {
                override val name: String = "Desktop"
            },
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
        val viewModel = AuthMethodsViewModel(
            api = AuthMethodsApi(http),
            auth = authRepository,
            linking = linking,
            sessionManager = sessionManager,
            browser = browser,
        )
        return viewModel to linking
    }

    @Test
    fun `link start failure exits linking state and reports start failure`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val redirectConfig = FakeOAuthRedirectConfig()
        redirectConfig.openError = IllegalStateException("bind failed")
        val settings = InMemorySettingsStore()
        val browser = RecordingBrowser()
        val (vm, linking) = buildViewModel(redirectConfig, settings, browser)
        runCurrent()

        vm.link(AuthProvider.GITHUB)
        runCurrent()

        assertEquals(uiText(Res.string.login_start_failed), vm.state.value.error)
        assertFalse(vm.state.value.linking)
        assertFalse(linking.awaiting)
        assertTrue(browser.opened.isEmpty())
        assertTrue(redirectConfig.closed >= 1)
        assertNull(settings.getString("provider_linking", "provider"))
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
