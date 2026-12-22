package ru.agimate.mobile.core.platform

import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.KeystoreTokenStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IosTokenStoreTest {

    @Test
    fun `tokens survive reload and clear wipes ciphertext and key`() {
        val settings = IosSettingsStore()
        val keys = InMemoryKeyStore()
        val store = KeystoreTokenStore(settings, IosSecretCipher(keys))
        try {
            store.clear()
            val tokens = AuthTokens(
                accessToken = "access-token",
                refreshToken = "refresh-token",
                sessionId = "session-id",
                renewAtMillis = 1_765_000_123_000L,
            )
            store.save(tokens)
            assertNotNull(settings.getString("agimate.auth", "payload"))

            val reloaded = KeystoreTokenStore(settings, IosSecretCipher(keys))
            assertEquals(tokens, reloaded.load())

            reloaded.clear()
            assertNull(reloaded.load())
            assertNull(settings.getString("agimate.auth", "payload"))

            val afterClear = KeystoreTokenStore(settings, IosSecretCipher(keys))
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
