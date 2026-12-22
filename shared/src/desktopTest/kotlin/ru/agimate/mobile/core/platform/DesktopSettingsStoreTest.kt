package ru.agimate.mobile.core.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSettingsStoreTest {

    private fun withStore(block: (DesktopSettingsStore, DesktopPaths, Path) -> Unit) {
        val temp = Files.createTempDirectory("agimate-settings-test-")
        try {
            val paths = DesktopPaths(
                dataDir = temp.resolve("data"),
                cacheDir = temp.resolve("cache"),
                downloadsDir = temp.resolve("downloads"),
            )
            block(DesktopSettingsStore(paths), paths, temp)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `roundtrip persists strings numbers booleans and clears`() = withStore { store, paths, _ ->
        store.putString("ui", "theme", "dark", sync = true)
        store.putInt("ui", "count", 42)
        store.putLong("ui", "stamp", 1_234_567_890_123L)
        store.putBoolean("ui", "flag", true)

        assertEquals("dark", store.getString("ui", "theme"))
        assertEquals(42, store.getInt("ui", "count"))
        assertEquals(1_234_567_890_123L, store.getLong("ui", "stamp"))
        assertTrue(store.getBoolean("ui", "flag"))

        // Файл лежит в каталоге данных ОС, и его читает новый экземпляр хранилища.
        val settingsFile = paths.dataDir.resolve("ui")
        assertTrue(Files.isRegularFile(settingsFile, LinkOption.NOFOLLOW_LINKS))
        val fresh = DesktopSettingsStore(paths)
        assertEquals("dark", fresh.getString("ui", "theme"))
        assertEquals(42, fresh.getInt("ui", "count"))

        store.remove("ui", "count")
        assertEquals(7, DesktopSettingsStore(paths).getInt("ui", "count", 7))

        store.clear("ui")
        assertNull(DesktopSettingsStore(paths).getString("ui", "theme"))
        assertFalse(DesktopSettingsStore(paths).getBoolean("ui", "flag"))
    }

    @Test
    fun `settings file is private 0600 and directory 0700`() = withStore { store, paths, _ ->
        store.putString("ui", "theme", "dark", sync = true)

        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rwx------"),
                Files.getPosixFilePermissions(paths.dataDir, LinkOption.NOFOLLOW_LINKS),
            )
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(paths.dataDir.resolve("ui"), LinkOption.NOFOLLOW_LINKS),
            )
        }

        // sync = false пишет на диск сразу, как и sync = true.
        store.putString("ui", "theme", "light", sync = false)
        assertEquals("light", DesktopSettingsStore(paths).getString("ui", "theme"))
        store.putString("ui", "theme", "dark", sync = true)
        assertEquals("dark", DesktopSettingsStore(paths).getString("ui", "theme"))
    }

    @Test
    fun `reading missing settings does not create data dir`() = withStore { store, paths, _ ->
        assertNull(store.getString("ui", "theme"))
        assertFalse(Files.exists(paths.dataDir, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun `file name must be a simple name`() = withStore { store, paths, _ ->
        val badNames = listOf("", "..", "../escape", "a/b", "a\\b", "a..b", "/abs", ".", "with space")
        for (name in badNames) {
            assertFailsWith<Exception> { store.putString(name, "k", "v") }
            assertFailsWith<Exception> { store.getString(name, "k") }
        }
        assertFalse(Files.exists(paths.dataDir, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun `symlinked settings file is rejected`() = withStore { store, paths, temp ->
        Files.createDirectories(paths.dataDir)
        if (hasPosix()) {
            Files.setPosixFilePermissions(
                paths.dataDir,
                PosixFilePermissions.fromString("rwx------"),
            )
        }
        val outside = temp.resolve("outside")
        Files.writeString(outside, "theme=dark\n")
        val target = paths.dataDir.resolve("ui")
        val linked = runCatching { Files.createSymbolicLink(target, outside) }.isSuccess
        if (!linked) return@withStore

        assertFailsWith<Exception> { store.putString("ui", "theme", "light") }
        assertFailsWith<Exception> { store.getString("ui", "theme") }
        assertEquals("theme=dark\n", Files.readString(outside))
        assertTrue(Files.isSymbolicLink(target))
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
}
