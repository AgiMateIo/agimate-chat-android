package ru.agimate.mobile.core.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSecretCipherTest {

    private fun withCipher(block: (DesktopSecretCipher, Path) -> Unit) {
        val previousHome = System.getProperty("user.home")
        val temp = Files.createTempDirectory("agimate-cipher-test-")
        try {
            System.setProperty("user.home", temp.toString())
            block(DesktopSecretCipher(), temp)
        } finally {
            if (previousHome == null) {
                System.clearProperty("user.home")
            } else {
                System.setProperty("user.home", previousHome)
            }
            temp.toFile().deleteRecursively()
        }
    }

    private fun keyFiles(home: Path): List<Path> {
        val keysDir = home.resolve(".agimate").resolve("keys")
        if (!Files.isDirectory(keysDir)) return emptyList()
        return Files.newDirectoryStream(keysDir).use { it.toList() }
    }

    @Test
    fun `round trip encrypts and decrypts without deterministic ciphertext`() = withCipher { cipher, _ ->
        val first = cipher.encrypt("session", "секрет-🔒")
        val second = cipher.encrypt("session", "секрет-🔒")

        assertEquals("секрет-🔒", cipher.decrypt("session", first))
        assertNotEquals(first, second)
    }

    @Test
    fun `malformed or foreign ciphertext decrypts to null`() = withCipher { cipher, _ ->
        val encoded = cipher.encrypt("session", "value")
        val tampered = Base64.getDecoder().decode(encoded).also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }

        assertNull(cipher.decrypt("session", "не-base64!!!"))
        assertNull(cipher.decrypt("session", ""))
        assertNull(cipher.decrypt("session", Base64.getEncoder().encodeToString(byteArrayOf(0))))
        assertNull(cipher.decrypt("session", Base64.getEncoder().encodeToString(byteArrayOf(16, 1, 2))))
        assertNull(cipher.decrypt("session", Base64.getEncoder().encodeToString(tampered)))
        assertNull(cipher.decrypt("other-alias", encoded))
    }

    @Test
    fun `dropKey removes key and next encrypt reissues a new one`() = withCipher { cipher, home ->
        val first = cipher.encrypt("session", "first-secret")
        assertEquals(1, keyFiles(home).size)

        cipher.dropKey("session")

        assertEquals(emptyList(), keyFiles(home))
        assertNull(cipher.decrypt("session", first))

        val second = cipher.encrypt("session", "second-secret")

        assertEquals(1, keyFiles(home).size)
        assertEquals("second-secret", cipher.decrypt("session", second))
        assertNull(cipher.decrypt("session", first))
    }

    @Test
    fun `key with group readable permissions is treated as unavailable`() = withCipher { cipher, home ->
        if (!hasPosix()) return@withCipher
        val encoded = cipher.encrypt("session", "secret")
        val key = keyFiles(home).single()
        Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-r--r--"))

        assertNull(cipher.decrypt("session", encoded))
        assertFailsWith<IllegalStateException> { cipher.encrypt("session", "again") }
    }

    @Test
    fun `symlinked key is treated as unavailable`() = withCipher { cipher, home ->
        if (!hasPosix()) return@withCipher
        val encoded = cipher.encrypt("session", "secret")
        val key = keyFiles(home).single()
        val moved = home.resolve("moved-key")
        Files.move(key, moved)
        Files.createSymbolicLink(key, moved)

        assertNull(cipher.decrypt("session", encoded))
        assertTrue(Files.isSymbolicLink(key))
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
}
