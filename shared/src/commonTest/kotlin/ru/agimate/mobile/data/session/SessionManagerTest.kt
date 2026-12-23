package ru.agimate.mobile.data.session

import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.auth.AuthApi
import ru.agimate.mobile.core.auth.AuthConfig
import ru.agimate.mobile.core.auth.AuthRepository
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.CurrentSession
import ru.agimate.mobile.core.auth.Pkce
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.DeviceInfo
import ru.agimate.mobile.core.platform.FileCache
import ru.agimate.mobile.core.push.NotificationPresenter
import ru.agimate.mobile.core.push.PushMessage
import ru.agimate.mobile.core.push.PushSubscriptions
import ru.agimate.mobile.core.push.PushTransport
import ru.agimate.mobile.core.push.SettingsPushRegistrationLog
import ru.agimate.mobile.core.realtime.RealtimeClient
import ru.agimate.mobile.core.realtime.RealtimeTokenApi
import ru.agimate.mobile.core.realtime.RealtimeUrl
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.files.AttachmentUploader
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.push.PushApi
import ru.agimate.mobile.data.user.UserApi
import ru.agimate.mobile.testing.FakeCrypto
import ru.agimate.mobile.testing.FakeOAuthRedirectConfig
import ru.agimate.mobile.testing.FakeRealtimeTransportFactory
import ru.agimate.mobile.testing.FakeSecretCipher
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.MutableNetworkMonitor
import ru.agimate.mobile.testing.RecordingLogger

/**
 * Собран из настоящих общих классов поверх MockEngine и фейковой платформы: проверяется не только
 * состояние сессии, но и побочные эффекты выхода — порядок снятия подписки и очистки.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionManagerTest {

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
        override val name: String = "Pixel 8"
    }

    private class Harness(
        val manager: SessionManager,
        val drafts: DraftStore,
        val notifications: RecordingPresenter,
        val files: FakeFileCache,
        val realtimeTransports: FakeRealtimeTransportFactory,
    )

    private fun TestScope.harness(
        settings: InMemorySettingsStore,
        journal: MutableList<String>,
        tokenStore: FakeTokenStore,
        transport: PushTransport = JournalPushTransport(journal),
    ): Harness {
        val clock = TokenRefresher.Clock { 1_000_000L }
        val http = mockClient({ request ->
            val path = request.url.encodedPath
            journal += "${request.method.value} $path"
            when {
                request.method == HttpMethod.Get && path == "/user/user/me" -> jsonResponse(
                    """{"response":{"id":"u-1","email":"e@example.com","displayName":"Test","role":"USER"}}"""
                )
                request.method == HttpMethod.Post && path == "/control/manage/centrifugo/token" ->
                    jsonResponse(
                        """{"response":{"connectionToken":"ct-1","subscriptionToken":"st-1","channel":"user:u-1","wsUrl":"wss://centrifugo.example/connection/websocket"}}"""
                    )
                request.method == HttpMethod.Delete && path == "/user/push/subscriptions" ->
                    jsonResponse("""{"response":"ok"}""")
                request.method == HttpMethod.Post && path == "/user/oauth2/logout" -> status(204)
                else -> status(404)
            }
        })
        val origins = OriginProvider(InMemorySettingsStore(), config)
        val authApi = AuthApi(http)
        val authRepository = AuthRepository(
            api = authApi,
            store = tokenStore,
            origins = origins,
            pkce = Pkce(FakeCrypto()),
            device = device,
            clock = clock,
            redirectConfig = FakeOAuthRedirectConfig(AuthConfig.redirectUri(config.useAppLink)),
        )
        val refresher = TokenRefresher(store = tokenStore, api = { authApi }, clock = clock)
        val realtimeTransports = FakeRealtimeTransportFactory()
        val realtime = RealtimeClient(
            tokens = RealtimeTokenApi(http),
            urls = RealtimeUrl(origins, config),
            network = MutableNetworkMonitor(),
            transportFactory = realtimeTransports,
            scope = backgroundScope,
            config = config,
            logger = RecordingLogger(),
        )
        val currentSession = CurrentSession(tokenStore, backgroundScope)
        val push = PushSubscriptions(
            transport = transport,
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
        val notifications = RecordingPresenter()
        val files = FakeFileCache()
        val manager = SessionManager(
            tokenStore = tokenStore,
            refresher = refresher,
            userApi = UserApi(http),
            authRepository = authRepository,
            realtime = realtime,
            currentSession = currentSession,
            push = push,
            notifications = notifications,
            drafts = drafts,
            files = files,
            scope = backgroundScope,
        )
        return Harness(manager, drafts, notifications, files, realtimeTransports)
    }

    @Test
    fun `clearing tokens stops realtime and wipes drafts notifications and files`() = runTest {
        val settings = InMemorySettingsStore()
        val journal = mutableListOf<String>()
        val tokenStore = FakeTokenStore(
            initial = AuthTokens("access", "refresh", "s-1"),
            onClear = { journal += "tokenStore.clear" },
        )
        val harness = harness(settings, journal, tokenStore)
        runCurrent()

        val active = assertIs<AppSession.Active>(harness.manager.state.value)
        assertEquals("u-1", active.profile.id)
        assertEquals("s-1", harness.manager.currentSessionId)
        val transport = harness.realtimeTransports.transports.single()
        assertFalse(transport.closed)

        harness.drafts.setText("s-1", "a-1", "не отправлено")
        advanceTimeBy(500)
        runCurrent()
        assertNotNull(settings.getString("agimate.drafts", "drafts"))

        tokenStore.clear()
        runCurrent()

        assertEquals(AppSession.SignedOut, harness.manager.state.value)
        assertTrue(transport.closed)
        assertTrue(harness.drafts.drafts.value.isEmpty())
        assertNull(settings.getString("agimate.drafts", "drafts"))
        assertEquals(1, harness.notifications.cancelAllCalls)
        assertTrue(harness.files.cleared)
    }

    @Test
    fun `signOut removes the push subscription before logout and clears tokens last`() = runTest {
        val settings = InMemorySettingsStore()
        val journal = mutableListOf<String>()
        val tokenStore = FakeTokenStore(
            initial = AuthTokens("access", "refresh", "s-1"),
            onClear = { journal += "tokenStore.clear" },
        )
        val harness = harness(settings, journal, tokenStore)
        runCurrent()
        assertEquals(AppSession.Active::class, harness.manager.state.value::class)
        journal.clear()

        harness.manager.signOut()

        assertEquals(
            listOf(
                "DELETE /user/push/subscriptions",
                "transport.dropTokens",
                "POST /user/oauth2/logout",
                "tokenStore.clear",
            ),
            journal,
        )
    }

    @Test
    fun `switchOrigin signs out and clears tokens before applying the new address`() = runTest {
        val settings = InMemorySettingsStore()
        val journal = mutableListOf<String>()
        val tokenStore = FakeTokenStore(
            initial = AuthTokens("access", "refresh", "s-1"),
            onClear = { journal += "tokenStore.clear" },
        )
        val harness = harness(settings, journal, tokenStore)
        runCurrent()
        journal.clear()

        harness.manager.switchOrigin { journal += "apply" }
        runCurrent()

        assertEquals(
            listOf(
                "DELETE /user/push/subscriptions",
                "transport.dropTokens",
                "POST /user/oauth2/logout",
                "tokenStore.clear",
                "apply",
            ),
            journal,
        )
        assertNull(tokenStore.load())
        assertEquals(AppSession.SignedOut, harness.manager.state.value)
    }
}

private class RecordingPresenter : NotificationPresenter {
    var cancelAllCalls: Int = 0
    val shown = mutableListOf<PushMessage>()

    override suspend fun ensureChannel() = Unit

    override suspend fun show(message: PushMessage) {
        shown += message
    }

    override fun cancel(sessionId: String) = Unit

    override fun cancelAll() {
        cancelAllCalls++
    }

    override fun areNotificationsEnabled(): Boolean = true
}

private class FakeFileCache : FileCache {
    var cleared: Boolean = false

    override fun clear() {
        cleared = true
    }
}

private class JournalPushTransport(
    private val journal: MutableList<String>,
    private val current: Map<String, String> = mapOf("rustore" to "T-1"),
) : PushTransport {
    override val configured: Boolean = true

    override fun start(
        onMessage: (PushMessage) -> Unit,
        onToken: (provider: String, token: String) -> Unit,
    ) = Unit

    override suspend fun tokens(): Map<String, String> = current

    override suspend fun dropTokens(tokens: Map<String, String>) {
        journal += "transport.dropTokens"
    }
}
