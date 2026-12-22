package ru.agimate.mobile.core.auth

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.DeviceInfo
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.testing.FakeCrypto
import ru.agimate.mobile.testing.FakeOAuthRedirectConfig
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Привязка принимается только в пятиминутном окне после круга, начатого этим приложением, и только
 * один раз на доказательство. Чужое или просроченное доказательство не должно доходить до сервера
 * и не должно показывать экран.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderLinkingTest {

    private val marksFile = "provider_linking"
    private val proofLifetimeMs = 5 * 60 * 1000L

    private fun repository(
        clock: TokenRefresher.Clock,
        redirectConfig: OAuthRedirectConfig,
    ): AuthRepository {
        val config = AppConfig(
            debug = false,
            apiOrigin = "https://api.agimate.io",
            siteOrigin = "https://agimate.io",
            allowOriginOverride = false,
            useAppLink = false,
            rustoreProjectId = "",
            appVersionName = "1.0",
        )
        return AuthRepository(
            api = AuthApi(mockClient({ status(500) })),
            store = FakeTokenStore(null),
            origins = OriginProvider(InMemorySettingsStore(), config),
            pkce = Pkce(FakeCrypto()),
            device = object : DeviceInfo {
                override val name: String = "Pixel 8"
            },
            clock = clock,
            redirectConfig = redirectConfig,
        )
    }

    private fun TestScope.linking(
        settings: InMemorySettingsStore,
        client: HttpClient,
        clock: TokenRefresher.Clock,
        redirectConfig: OAuthRedirectConfig = FakeOAuthRedirectConfig(),
    ): ProviderLinking = ProviderLinking(
        settings = settings,
        repository = repository(clock, redirectConfig),
        api = AuthMethodsApi(client),
        scope = backgroundScope,
        clock = clock,
    )

    private fun ok(provider: String?, outcome: String) =
        """{"response":{"provider":${provider?.let { "\"$it\"" } ?: "null"},"outcome":"$outcome"}}"""

    @Test
    fun `begin marks the round and returns the linking url`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(500) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })

        val url = Url(linking.begin(AuthProvider.GITHUB))

        assertEquals("/user/oauth2/authorization/github", url.encodedPath)
        assertEquals("1", url.parameters["link"])
        assertNull(url.parameters["code_challenge"])
        assertEquals("github", settings.getString(marksFile, "provider"))
        assertEquals(1_000L, settings.getLong(marksFile, "started_at"))
        assertTrue(linking.awaiting)
        assertEquals(LinkState.Idle, linking.state.value)
    }

    @Test
    fun `redeem after five minutes is ignored silently`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok("GITHUB", "LINKED")) })
        var now = 1_000L
        val linking = linking(settings, client, TokenRefresher.Clock { now })
        linking.begin(AuthProvider.GITHUB)

        now += proofLifetimeMs + 1
        linking.redeem("proof-1", null)
        runCurrent()

        assertEquals(0, capturedRequests(client).size)
        assertEquals(LinkState.Idle, linking.state.value)
    }

    @Test
    fun `redeem without started marks is ignored silently`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok("GITHUB", "LINKED")) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })

        linking.redeem("proof-1", AuthProvider.GITHUB)
        runCurrent()

        assertEquals(0, capturedRequests(client).size)
        assertEquals(LinkState.Idle, linking.state.value)
    }

    @Test
    fun `the same proof is redeemed only once`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok("GITHUB", "LINKED")) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.GITHUB)

        linking.redeem("proof-1", AuthProvider.GITHUB)
        runCurrent()
        linking.redeem("proof-1", AuthProvider.GITHUB)
        runCurrent()

        assertEquals(1, capturedRequests(client).size)
        assertEquals(
            LinkState.Done(AuthProvider.GITHUB, LinkOutcome.LINKED),
            linking.state.value,
        )
    }

    @Test
    fun `successful redeem reports the provider named by the server`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok("GITHUB", "LINKED")) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.YANDEX)

        linking.redeem("proof-1", null)
        assertEquals(LinkState.Working(AuthProvider.YANDEX), linking.state.value)
        runCurrent()

        assertEquals(
            LinkState.Done(AuthProvider.GITHUB, LinkOutcome.LINKED),
            linking.state.value,
        )
        val request = capturedRequests(client).single()
        assertEquals("/user/auth/methods/link", request.url.encodedPath)
        assertNull(settings.getString(marksFile, "provider"))
        assertNull(settings.getString(marksFile, "started_at"))
        assertFalse(linking.awaiting)
    }

    @Test
    fun `successful redeem keeps the known provider when the server stays silent`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok(null, "ALREADY_YOURS")) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.GITHUB)

        linking.redeem("proof-1", null)
        runCurrent()

        assertEquals(
            LinkState.Done(AuthProvider.GITHUB, LinkOutcome.ALREADY_YOURS),
            linking.state.value,
        )
    }

    @Test
    fun `403 turns into an expired-proof message`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(403, """{"error":{"message":"expired"}}""") })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.GITHUB)

        linking.redeem("proof-1", AuthProvider.GITHUB)
        runCurrent()

        val state = linking.state.value
        assertIs<LinkState.Failed>(state)
        assertEquals(uiText(Res.string.link_proof_expired), state.text)
    }

    @Test
    fun `consume returns the state to idle`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ jsonResponse(ok("GITHUB", "LINKED")) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.GITHUB)
        linking.redeem("proof-1", AuthProvider.GITHUB)
        runCurrent()

        linking.consume()

        assertEquals(LinkState.Idle, linking.state.value)
    }

    @Test
    fun `abandon does not erase the marks`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(500) })
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L })
        linking.begin(AuthProvider.GITHUB)

        linking.abandon()

        assertFalse(linking.awaiting)
        assertEquals("github", settings.getString(marksFile, "provider"))
        assertEquals(1_000L, settings.getLong(marksFile, "started_at"))
    }

    @Test
    fun `begin failure does not mark the round`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(500) })
        val redirectConfig = FakeOAuthRedirectConfig()
        redirectConfig.openError = IllegalStateException("bind failed")
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L }, redirectConfig)

        assertFailsWith<IllegalStateException> { linking.begin(AuthProvider.GITHUB) }

        assertNull(settings.getString(marksFile, "provider"))
        assertNull(settings.getString(marksFile, "started_at"))
        assertFalse(linking.awaiting)
    }

    @Test
    fun `abandon closes the pending redirect round`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(500) })
        val redirectConfig = FakeOAuthRedirectConfig()
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L }, redirectConfig)
        linking.begin(AuthProvider.GITHUB)

        linking.abandon()

        assertEquals(1, redirectConfig.closed)
        assertFalse(linking.awaiting)
    }

    @Test
    fun `failed closes the pending redirect round`() = runTest {
        val settings = InMemorySettingsStore()
        val client = mockClient({ status(500) })
        val redirectConfig = FakeOAuthRedirectConfig()
        val linking = linking(settings, client, TokenRefresher.Clock { 1_000L }, redirectConfig)
        linking.begin(AuthProvider.GITHUB)

        linking.failed()

        assertEquals(1, redirectConfig.closed)
        assertFalse(linking.awaiting)
    }
}
