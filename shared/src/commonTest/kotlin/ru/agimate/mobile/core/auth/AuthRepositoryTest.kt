package ru.agimate.mobile.core.auth

import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.DeviceInfo
import ru.agimate.mobile.testing.FakeCrypto
import ru.agimate.mobile.testing.FakeOAuthRedirectConfig
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.InMemorySettingsStore

class AuthRepositoryTest {

    private val base64Url = Regex("^[A-Za-z0-9\\-_]{43}$")

    private val loopbackRedirect = "http://127.0.0.1:41234/callback?state=abc"

    private val device = object : DeviceInfo {
        override val name: String = "Pixel 8"
    }

    private val appConfig = AppConfig(
        debug = false,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://agimate.io",
        allowOriginOverride = false,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "1.0",
    )

    private fun repository(
        client: HttpClient = mockClient({ status(500) }),
        store: TokenStore = FakeTokenStore(null),
        redirectConfig: OAuthRedirectConfig = FakeOAuthRedirectConfig(loopbackRedirect),
        clock: TokenRefresher.Clock = TokenRefresher.Clock { 1_000L },
    ): AuthRepository = AuthRepository(
        api = AuthApi(client),
        store = store,
        origins = OriginProvider(InMemorySettingsStore(), appConfig),
        pkce = Pkce(FakeCrypto()),
        device = device,
        clock = clock,
        redirectConfig = redirectConfig,
    )

    @Test
    fun `authorization uri carries the provider — redirect from config and PKCE challenge`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val uri = Url(repository(redirectConfig = redirectConfig).authorizationUri(AuthProvider.GOOGLE))

        assertEquals("https", uri.protocol.name)
        assertEquals("api.agimate.io", uri.host)
        assertEquals("/user/oauth2/authorization/google", uri.encodedPath)
        assertEquals(loopbackRedirect, uri.parameters["redirect_to"])
        val challenge = uri.parameters["code_challenge"]
        assertTrue(base64Url.matches(challenge.orEmpty()), challenge.orEmpty())
        assertEquals(listOf(loopbackRedirect), redirectConfig.opened)
    }

    @Test
    fun `referral code is sent only when it is not blank`() = runTest {
        val repository = repository()

        val without = Url(repository.authorizationUri(AuthProvider.GOOGLE, referralCode = "   "))
        assertNull(without.parameters["ref"])

        val with = Url(
            repository.authorizationUri(AuthProvider.GOOGLE, referralCode = "promo 2026/&")
        )
        // Спецсимволы в ref не должны дробить query: разобранное значение — то же, что передали.
        assertEquals("promo 2026/&", with.parameters["ref"])
        assertFalse(with.toString().contains(" "))
    }

    @Test
    fun `linking uri asks for a link with the configured redirect and no PKCE challenge`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val uri = Url(repository(redirectConfig = redirectConfig).linkingUri(AuthProvider.GITHUB))

        assertEquals("/user/oauth2/authorization/github", uri.encodedPath)
        assertEquals("1", uri.parameters["link"])
        assertEquals(loopbackRedirect, uri.parameters["redirect_to"])
        assertNull(uri.parameters["code_challenge"])
        assertEquals(listOf(loopbackRedirect), redirectConfig.opened)
    }

    @Test
    fun `exchange without a started login reports the lost verifier`() = runTest {
        val client = mockClient({ status(500) })
        val result = repository(client = client).exchangeCode("code-1")

        assertTrue(result.isFailure)
        assertIs<PendingLoginLost>(result.exceptionOrNull())
        assertEquals(0, capturedRequests(client).size)
    }

    @Test
    fun `abandoning a login closes the redirect round and loses the verifier`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val repository = repository(redirectConfig = redirectConfig)
        repository.authorizationUri(AuthProvider.GOOGLE)

        repository.abandonPendingLogin()

        assertEquals(1, redirectConfig.closed)
        val result = repository.exchangeCode("code-1")

        assertIs<PendingLoginLost>(result.exceptionOrNull())
    }

    @Test
    fun `exchange spends the verifier once and uses the redirect from the started round`() = runTest {
        val store = FakeTokenStore(null)
        val client = mockClient({
            jsonResponse(
                """
                {"response":{"accessToken":"access-1","refreshToken":"refresh-1",
                 "expiresIn":3600,"sessionId":"session-1"}}
                """.trimIndent(),
            )
        })
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val repository = repository(client = client, store = store, redirectConfig = redirectConfig)
        repository.authorizationUri(AuthProvider.GOOGLE)
        redirectConfig.redirect = "http://127.0.0.1:49999/callback?state=next"

        val result = repository.exchangeCode("code-1")

        assertTrue(result.isSuccess)
        val request = capturedRequests(client).single()
        assertEquals("/user/oauth2/native/token", request.url.encodedPath)
        val body = ApiJson.decodeFromString(NativeTokenRequest.serializer(), request.bodyText())
        assertEquals("code-1", body.code)
        assertTrue(base64Url.matches(body.codeVerifier), body.codeVerifier)
        assertEquals(loopbackRedirect, body.redirectUri)
        assertEquals("Pixel 8", body.deviceName)
        assertEquals("access-1", store.load()?.accessToken)
        assertTrue(redirectConfig.closed >= 1)

        val second = repository.exchangeCode("code-1")
        assertIs<PendingLoginLost>(second.exceptionOrNull())
        assertEquals(1, capturedRequests(client).size)
    }

    @Test
    fun `open round failure propagates from authorization uri`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        redirectConfig.openError = IllegalStateException("bind failed")
        val repository = repository(redirectConfig = redirectConfig)

        val failure = assertFailsWith<IllegalStateException> {
            repository.authorizationUri(AuthProvider.GOOGLE)
        }
        assertEquals("bind failed", failure.message)

        val result = repository.exchangeCode("code-1")
        assertIs<PendingLoginLost>(result.exceptionOrNull())
    }

    @Test
    fun `failed new round drops the previous pending login and redirect round`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val repository = repository(redirectConfig = redirectConfig)
        repository.authorizationUri(AuthProvider.GOOGLE)

        redirectConfig.openError = IllegalStateException("bind failed")
        assertFailsWith<IllegalStateException> { repository.authorizationUri(AuthProvider.GOOGLE) }

        val result = repository.exchangeCode("code-1")
        assertIs<PendingLoginLost>(result.exceptionOrNull())
        assertTrue(redirectConfig.closed >= 1)
    }

    @Test
    fun `failed linking round also drops the previous pending login`() = runTest {
        val redirectConfig = FakeOAuthRedirectConfig(loopbackRedirect)
        val repository = repository(redirectConfig = redirectConfig)
        repository.authorizationUri(AuthProvider.GOOGLE)

        redirectConfig.openError = IllegalStateException("bind failed")
        assertFailsWith<IllegalStateException> { repository.linkingUri(AuthProvider.GITHUB) }

        val result = repository.exchangeCode("code-1")
        assertIs<PendingLoginLost>(result.exceptionOrNull())
    }

    @Test
    fun `sign in stores the pair with renewal at nine tenths of the lifetime`() = runTest {
        val store = FakeTokenStore(null)
        val client = mockClient({
            jsonResponse(
                """
                {"response":{"accessToken":"access-1","refreshToken":"refresh-1",
                 "expiresIn":3600,"sessionId":"session-1"}}
                """.trimIndent(),
            )
        })
        val repository = repository(client = client, store = store, clock = { 1_000L })

        val result = repository.signIn(" user@example.com ", "secret")

        assertTrue(result.isSuccess)
        val request = capturedRequests(client).single()
        assertEquals("/user/auth/login", request.url.encodedPath)
        val body = ApiJson.decodeFromString(PasswordLoginRequest.serializer(), request.bodyText())
        assertEquals("user@example.com", body.email)
        assertEquals("Pixel 8", body.deviceName)
        assertEquals(
            AuthTokens(
                accessToken = "access-1",
                refreshToken = "refresh-1",
                sessionId = "session-1",
                renewAtMillis = 1_000L + 3_600L * 900L,
                origin = "https://api.agimate.io",
            ),
            store.load(),
        )
    }

    @Test
    fun `logout clears local tokens even when the server refuses`() = runTest {
        val store = FakeTokenStore(AuthTokens("access-1", "refresh-1", "session-1"))
        val client = mockClient({ status(500) })
        val repository = repository(client = client, store = store)

        repository.logout()

        assertTrue(store.cleared)
        assertNull(store.load())
        val request = capturedRequests(client).single()
        assertEquals("/user/oauth2/logout", request.url.encodedPath)
        val body = ApiJson.decodeFromString(LogoutRequest.serializer(), request.bodyText())
        assertEquals("refresh-1", body.refreshToken)
    }
}
