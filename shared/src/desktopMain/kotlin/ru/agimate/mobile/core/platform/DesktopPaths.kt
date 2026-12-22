package ru.agimate.mobile.core.platform

import java.nio.file.Path

/**
 * Каталоги desktop-хранилищ по правилам ОС, а не внутри домашнего профиля наугад.
 *
 * `dataDir` — данные приложения (настройки, ключи шифрования), `cacheDir` — то, что стирается
 * при выходе из аккаунта, `downloadsDir` — сохранённые человеком файлы, которые переживают
 * очистку. Конкретные пути задаёт [desktopPathsFor] с учётом ОС и переменных окружения.
 */
class DesktopPaths(
    val dataDir: Path,
    val cacheDir: Path,
    val downloadsDir: Path,
) {
    val keysDir: Path get() = dataDir.resolve("keys")

    companion object {
        /**
         * Пути для текущего пользователя. Непустой абсолютный `user.home` обязателен: без него
         * нельзя понять, чей профиль защищаем, и строить пути «от текущего каталога» опасно.
         */
        fun forCurrentUser(): DesktopPaths {
            val homeRaw = System.getProperty("user.home").orEmpty()
            check(homeRaw.isNotBlank()) { "user.home не задан" }
            val home = runCatching { Path.of(homeRaw) }.getOrElse {
                throw IllegalStateException("user.home не путь: $homeRaw", it)
            }
            check(home.isAbsolute) { "user.home не абсолютный: $homeRaw" }
            return desktopPathsFor(System.getProperty("os.name").orEmpty(), home, System.getenv())
        }
    }
}

/**
 * Пути для заданной ОС, домашнего каталога и окружения. Вынесено отдельно, чтобы тесты не
 * трогали реальный профиль и могли проверить раскладку всех ОС на любой машине.
 */
internal fun desktopPathsFor(osName: String, home: Path, env: Map<String, String>): DesktopPaths {
    val os = osName.lowercase()
    return when {
        "mac" in os || "darwin" in os -> DesktopPaths(
            dataDir = home.resolve("Library/Application Support/AgiMate"),
            cacheDir = home.resolve("Library/Caches/AgiMate"),
            downloadsDir = home.resolve("Downloads/AgiMate"),
        )

        "win" in os -> DesktopPaths(
            dataDir = envDir(env["APPDATA"]) { it.resolve("AgiMate") }
                ?: home.resolve("AppData/Roaming/AgiMate"),
            cacheDir = envDir(env["LOCALAPPDATA"]) { it.resolve("AgiMate").resolve("cache") }
                ?: home.resolve("AppData/Local/AgiMate/cache"),
            downloadsDir = home.resolve("Downloads/AgiMate"),
        )

        else -> DesktopPaths(
            dataDir = absoluteEnvDir(env["XDG_DATA_HOME"])?.resolve("agimate")
                ?: home.resolve(".local/share/agimate"),
            cacheDir = absoluteEnvDir(env["XDG_CACHE_HOME"])?.resolve("agimate")
                ?: home.resolve(".cache/agimate"),
            downloadsDir = home.resolve("Downloads/AgiMate"),
        )
    }
}

/** Непустой абсолютный путь из окружения; пустые и относительные значения не годятся. */
private fun absoluteEnvDir(raw: String?): Path? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    val path = runCatching { Path.of(value) }.getOrNull() ?: return null
    return path.takeIf { it.isAbsolute }
}

/**
 * Windows-каталог из окружения: пустые и относительные значения игнорируются, как и у XDG.
 * На Windows `APPDATA`/`LOCALAPPDATA` приходят абсолютными, а тест на любой ОС передаёт свой
 * абсолютный путь.
 */
private fun envDir(raw: String?, append: (Path) -> Path): Path? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    return runCatching { append(Path.of(value)) }.getOrNull()?.takeIf { it.isAbsolute }
}
