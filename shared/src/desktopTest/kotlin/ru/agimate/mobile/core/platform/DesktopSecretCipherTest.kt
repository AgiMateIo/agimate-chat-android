package ru.agimate.mobile.core.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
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

    private fun withCipher(block: (DesktopSecretCipher, DesktopPaths) -> Unit) {
        val temp = Files.createTempDirectory("agimate-cipher-test-")
        try {
            val paths = DesktopPaths(
                dataDir = temp.resolve("data"),
                cacheDir = temp.resolve("cache"),
                downloadsDir = temp.resolve("downloads"),
            )
            block(DesktopSecretCipher(paths), paths)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    private fun keyFiles(paths: DesktopPaths): List<Path> {
        val keysDir = paths.keysDir
        if (!Files.isDirectory(keysDir, LinkOption.NOFOLLOW_LINKS)) return emptyList()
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
    fun `dropKey removes key and next encrypt reissues a new one`() = withCipher { cipher, paths ->
        val first = cipher.encrypt("session", "first-secret")
        assertEquals(1, keyFiles(paths).size)

        cipher.dropKey("session")

        assertEquals(emptyList(), keyFiles(paths))
        assertNull(cipher.decrypt("session", first))

        val second = cipher.encrypt("session", "second-secret")

        assertEquals(1, keyFiles(paths).size)
        assertEquals("second-secret", cipher.decrypt("session", second))
        assertNull(cipher.decrypt("session", first))
    }

    @Test
    fun `key file is 0600 inside 0700 directory`() = withCipher { cipher, paths ->
        if (!hasPosix()) return@withCipher
        cipher.encrypt("session", "secret")

        val key = keyFiles(paths).single()
        assertEquals(
            PosixFilePermissions.fromString("rw-------"),
            Files.getPosixFilePermissions(key, LinkOption.NOFOLLOW_LINKS),
        )
        assertEquals(
            PosixFilePermissions.fromString("rwx------"),
            Files.getPosixFilePermissions(paths.keysDir, LinkOption.NOFOLLOW_LINKS),
        )
        assertEquals(
            PosixFilePermissions.fromString("rwx------"),
            Files.getPosixFilePermissions(paths.dataDir, LinkOption.NOFOLLOW_LINKS),
        )
    }

    @Test
    fun `key with group readable permissions is treated as unavailable`() = withCipher { cipher, paths ->
        if (!hasPosix()) return@withCipher
        val encoded = cipher.encrypt("session", "secret")
        val key = keyFiles(paths).single()
        Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-r--r--"))

        assertNull(cipher.decrypt("session", encoded))
        assertFailsWith<IllegalStateException> { cipher.encrypt("session", "again") }
    }

    @Test
    fun `symlinked key is treated as unavailable`() = withCipher { cipher, paths ->
        if (!hasPosix()) return@withCipher
        val encoded = cipher.encrypt("session", "secret")
        val key = keyFiles(paths).single()
        val moved = paths.dataDir.resolve("moved-key")
        Files.move(key, moved)
        Files.createSymbolicLink(key, moved)

        assertNull(cipher.decrypt("session", encoded))
        assertFailsWith<IllegalStateException> { cipher.encrypt("session", "again") }
        assertTrue(Files.isSymbolicLink(key))
        assertEquals(32L, Files.size(moved))
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
}
