package ru.agimate.mobile.core.platform

import platform.Foundation.NSUUID
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSecretCipherTest {

    @Test
    fun `encrypt decrypt round trips and format has four parts`() {
        val cipher = IosSecretCipher(InMemoryKeyStore())
        val encoded = cipher.encrypt("agimate.tokens.v1", "access|refresh|session|123")
        assertEquals(4, encoded.split('.').size)
        assertTrue(encoded.startsWith("v1."))
        assertEquals("access|refresh|session|123", cipher.decrypt("agimate.tokens.v1", encoded))
    }

    @Test
    fun `encrypt decrypt round trips empty and unicode text`() {
        val cipher = IosSecretCipher(InMemoryKeyStore())
        assertEquals("", cipher.decrypt("agimate.drafts.key", cipher.encrypt("agimate.drafts.key", "")))
        assertEquals(
            "привет\nмир",
            cipher.decrypt("agimate.drafts.key", cipher.encrypt("agimate.drafts.key", "привет\nмир")),
        )
    }

    @Test
    fun `tampered ciphertext iv mac or garbage decrypts to null`() {
        val cipher = IosSecretCipher(InMemoryKeyStore())
        val alias = "agimate.tokens.v1"
        val parts = cipher.encrypt(alias, "secret value").split('.')
        assertEquals(4, parts.size)

        val tamperedCiphertext = listOf(parts[0], parts[1], flipFirstChar(parts[2]), parts[3]).joinToString(".")
        assertNull(cipher.decrypt(alias, tamperedCiphertext))

        val tamperedIv = listOf(parts[0], flipFirstChar(parts[1]), parts[2], parts[3]).joinToString(".")
        assertNull(cipher.decrypt(alias, tamperedIv))

        val tamperedMac = listOf(parts[0], parts[1], parts[2], flipFirstChar(parts[3])).joinToString(".")
        assertNull(cipher.decrypt(alias, tamperedMac))

        assertNull(cipher.decrypt(alias, "garbage"))
        assertNull(cipher.decrypt(alias, ""))
        assertNull(cipher.decrypt(alias, "v2.${parts[1]}.${parts[2]}.${parts[3]}"))
        assertNull(cipher.decrypt(alias, "v1.${parts[1]}.${parts[2]}"))
        assertNull(cipher.decrypt(alias, "v1.*.${parts[2]}.${parts[3]}"))
    }

    @Test
    fun `dropKey makes old ciphertext unreadable and next encrypt uses new key`() {
        val keyStore = InMemoryKeyStore()
        val cipher = IosSecretCipher(keyStore)
        val alias = "agimate.drafts.key"
        val encoded = cipher.encrypt(alias, "draft")
        assertEquals("draft", cipher.decrypt(alias, encoded))

        cipher.dropKey(alias)
        assertNull(cipher.decrypt(alias, encoded))
        assertFalse(keyStore.contains(alias), "decrypt must not recreate a dropped key")

        val next = cipher.encrypt(alias, "draft")
        assertTrue(keyStore.contains(alias))
        assertEquals("draft", cipher.decrypt(alias, next))
        assertFalse(encoded == next)
        assertTrue(keyStore.readOrCreateCalls >= 2)
        assertTrue(keyStore.readCalls >= 1)
    }

    @Test
    fun `different alias derives different key and decrypts null`() {
        val cipher = IosSecretCipher(InMemoryKeyStore())
        val encoded = cipher.encrypt("alias.one", "text")
        assertNull(cipher.decrypt("alias.two", encoded))
        assertEquals("text", cipher.decrypt("alias.one", encoded))
    }

    /**
     * Реальный Keychain требует бандла приложения с подписью: отдельный simulator test-бинер
     * (Gradle `iosSimulatorArm64Test`) запускается без Info.plist и entitlements, и
     * `SecItemAdd` возвращает `errSecNotAvailable` (-25291). Тест включается при запуске в
     * iOS-приложении; логика шифра проверяется выше через [InMemoryKeyStore].
     */
    @Ignore
    @Test
    fun `keychain stores and drops key and rejects unknown alias`() {
        val keychain = KeychainIosKeyStore()
        val alias = "ru.agimate.test.${NSUUID().UUIDString}"
        val missing = "ru.agimate.test.missing.${NSUUID().UUIDString}"
        try {
            keychain.drop(missing)

            val first = keychain.readOrCreate(alias)
            assertEquals(32, first.size)
            val second = keychain.readOrCreate(alias)
            assertTrue(first.contentEquals(second))

            keychain.drop(alias)
            val third = keychain.readOrCreate(alias)
            assertEquals(32, third.size)
            assertFalse(first.contentEquals(third))
        } finally {
            keychain.drop(alias)
        }
    }

    private fun flipFirstChar(part: String): String {
        val replacement = if (part.first() == 'A') 'B' else 'A'
        return replacement + part.substring(1)
    }

    private class InMemoryKeyStore : IosKeyStore {
        private val keys = mutableMapOf<String, ByteArray>()
        private var generation = 0
        var readOrCreateCalls: Int = 0
            private set
        var readCalls: Int = 0
            private set

        fun contains(alias: String): Boolean = keys.containsKey(alias)

        override fun readOrCreate(alias: String): ByteArray {
            readOrCreateCalls++
            return keys.getOrPut(alias) {
                val current = generation++
                ByteArray(32) { (it + current).toByte() }
            }
        }

        override fun read(alias: String): ByteArray? {
            readCalls++
            return keys[alias]?.copyOf()
        }

        override fun drop(alias: String) {
            keys.remove(alias)
        }
    }
}
