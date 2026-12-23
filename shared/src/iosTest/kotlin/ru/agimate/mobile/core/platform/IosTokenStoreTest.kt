package ru.agimate.mobile.core.platform

import ru.agimate.mobile.app.iosAppConfig
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.KeystoreTokenStore
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IosTokenStoreTest {

    @Test
    fun `tokens survive reload and clear wipes ciphertext and key`() {
        val settings = IosSettingsStore()
        val keys = InMemoryKeyStore()
        val origins = OriginProvider(InMemorySettingsStore(), iosAppConfig(dev = false, versionName = "test"))
        val store = KeystoreTokenStore(settings, IosSecretCipher(keys), origins)
        try {
            store.clear()
            val tokens = AuthTokens(
                accessToken = "access-token",
                refreshToken = "refresh-token",
                sessionId = "session-id",
                renewAtMillis = 1_765_000_123_000L,
                origin = origins.current,
            )
            store.save(tokens)
            assertNotNull(settings.getString("agimate.auth", "payload"))

            val reloaded = KeystoreTokenStore(settings, IosSecretCipher(keys), origins)
            assertEquals(tokens, reloaded.load())

            reloaded.clear()
            assertNull(reloaded.load())
            assertNull(settings.getString("agimate.auth", "payload"))

            val afterClear = KeystoreTokenStore(settings, IosSecretCipher(keys), origins)
            assertNull(afterClear.load())
        } finally {
            store.clear()
            settings.clear("agimate.auth", sync = true)
        }
    }

    private class InMemoryKeyStore : IosKeyStore {
        private val keys = mutableMapOf<String, ByteArray>()
        private var generation = 0

        override fun readOrCreate(alias: String): ByteArray {
            return keys.getOrPut(alias) {
                val current = generation++
                ByteArray(32) { (it + current).toByte() }
            }
        }

        override fun read(alias: String): ByteArray? = keys[alias]?.copyOf()

        override fun drop(alias: String) {
            keys.remove(alias)
        }
    }
}
