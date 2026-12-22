package ru.agimate.mobile.core.platform

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopPathsTest {

    // Синтетический абсолютный дом: тест не должен ни читать, ни создавать реальный профиль.
    private val home: Path = Path.of("agimate-test-home").toAbsolutePath()

    @Test
    fun `macos uses library application support and caches`() {
        val paths = desktopPathsFor("Mac OS X", home, emptyMap())

        assertEquals(home.resolve("Library/Application Support/AgiMate"), paths.dataDir)
        assertEquals(home.resolve("Library/Caches/AgiMate"), paths.cacheDir)
        assertEquals(home.resolve("Downloads/AgiMate"), paths.downloadsDir)
        assertEquals(paths.dataDir.resolve("keys"), paths.keysDir)
    }

    @Test
    fun `linux respects xdg variables and falls back to dotfiles`() {
        val xdg = desktopPathsFor(
            "Linux",
            home,
            mapOf(
                "XDG_DATA_HOME" to "/xdg/data",
                "XDG_CACHE_HOME" to "/xdg/cache",
            ),
        )
        assertEquals(Path.of("/xdg/data/agimate"), xdg.dataDir)
        assertEquals(Path.of("/xdg/cache/agimate"), xdg.cacheDir)
        assertEquals(home.resolve("Downloads/AgiMate"), xdg.downloadsDir)
        assertEquals(xdg.dataDir.resolve("keys"), xdg.keysDir)

        val fallback = desktopPathsFor("Linux", home, emptyMap())
        assertEquals(home.resolve(".local/share/agimate"), fallback.dataDir)
        assertEquals(home.resolve(".cache/agimate"), fallback.cacheDir)
        assertEquals(home.resolve("Downloads/AgiMate"), fallback.downloadsDir)

        // Пустые и относительные значения XDG игнорируются: путь обязан быть абсолютным.
        val ignored = desktopPathsFor(
            "Linux",
            home,
            mapOf(
                "XDG_DATA_HOME" to "relative/data",
                "XDG_CACHE_HOME" to "",
            ),
        )
        assertEquals(home.resolve(".local/share/agimate"), ignored.dataDir)
        assertEquals(home.resolve(".cache/agimate"), ignored.cacheDir)
    }

    @Test
    fun `windows uses roaming appdata and localappdata`() {
        val roaming = home.resolve("roaming").toString()
        val local = home.resolve("local").toString()
        val withEnv = desktopPathsFor(
            "Windows 11",
            home,
            mapOf(
                "APPDATA" to roaming,
                "LOCALAPPDATA" to local,
            ),
        )
        assertEquals(home.resolve("roaming/AgiMate"), withEnv.dataDir)
        assertEquals(home.resolve("local/AgiMate/cache"), withEnv.cacheDir)
        assertEquals(home.resolve("Downloads/AgiMate"), withEnv.downloadsDir)
        assertEquals(withEnv.dataDir.resolve("keys"), withEnv.keysDir)

        // Пустые значения окружения ведут к запасным каталогам под домашним.
        val fallback = desktopPathsFor(
            "Windows 10",
            home,
            mapOf("APPDATA" to "", "LOCALAPPDATA" to " "),
        )
        assertEquals(home.resolve("AppData/Roaming/AgiMate"), fallback.dataDir)
        assertEquals(home.resolve("AppData/Local/AgiMate/cache"), fallback.cacheDir)
        assertEquals(home.resolve("Downloads/AgiMate"), fallback.downloadsDir)

        // Относительные значения окружения тоже не годятся.
        val relative = desktopPathsFor(
            "Windows 11",
            home,
            mapOf("APPDATA" to "relative/roaming", "LOCALAPPDATA" to "relative/local"),
        )
        assertEquals(home.resolve("AppData/Roaming/AgiMate"), relative.dataDir)
        assertEquals(home.resolve("AppData/Local/AgiMate/cache"), relative.cacheDir)
    }

    @Test
    fun `current user paths reject blank, relative and malformed user home`() {
        val original = System.getProperty("user.home")
        try {
            listOf("", " ", "relative/home", "bad\u0000path").forEach { invalid ->
                System.setProperty("user.home", invalid)
                assertFailsWith<IllegalStateException>("user.home=$invalid") {
                    DesktopPaths.forCurrentUser()
                }
            }
        } finally {
            if (original == null) System.clearProperty("user.home") else System.setProperty("user.home", original)
        }
    }
}
