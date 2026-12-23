package ru.agimate.mobile.core.auth

import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.testing.FakeSecretCipher
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Пара принадлежит серверу, который её выдал. Смена адреса не должна превращать старые токены
 * в чужие учётные данные на новом сервере.
 */
class TokenStoreOriginTest {

    private val config = AppConfig(
        debug = true,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://agimate.io",
        allowOriginOverride = true,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "test",
    )

    private val settings = InMemorySettingsStore()
    private val cipher = FakeSecretCipher()
    private val origins = OriginProvider(settings, config)

    private fun store() = KeystoreTokenStore(settings = settings, cipher = cipher, origins = origins)

    private fun tokens(origin: String) = AuthTokens(
        accessToken = "access",
        refreshToken = "refresh",
        sessionId = "session",
        renewAtMillis = 1_000L,
        origin = origin,
    )

    @Test
    fun `tokens are discarded when the origin changes`() {
        val store = store()
        val first = origins.current
        store.save(tokens(first))
        assertNotNull(store.load())

        assertNotNull(origins.override("http://10.0.2.2:8000"))

        assertNull(store.load())
        assertNull(store.tokens.value)
        assertNull(settings.getString("agimate.auth", "payload"))
    }

    @Test
    fun `a pair issued by another origin is not saved under the current one`() {
        val store = store()
        val previous = origins.current
        assertNotNull(origins.override("http://10.0.2.2:8000"))

        store.save(tokens(previous))

        assertNull(store.load())
        assertNull(settings.getString("agimate.auth", "payload"))
    }

    @Test
    fun `legacy payload without an origin is bound to the current origin and dropped on switch`() {
        val legacy = listOf("access", "refresh", "session", "1000").joinToString("|")
        settings.putString("agimate.auth", "payload", cipher.encrypt("agimate.tokens.v1", legacy))

        val first = store()
        val loaded = assertNotNull(first.load())
        assertEquals(origins.current, loaded.origin)
        assertEquals(1_000L, loaded.renewAtMillis)

        assertNotNull(origins.override("http://10.0.2.2:8000"))
        assertNull(store().load())
    }
}
