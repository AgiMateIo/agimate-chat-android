package ru.agimate.mobile.core.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.files.DesktopCachedFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopExternalActionsTest {

    private inline fun withTemp(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("agimate-external-actions-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun actionsFor(dir: Path): DesktopExternalActions = DesktopExternalActions(
        DesktopPaths(
            dataDir = dir.resolve("data"),
            cacheDir = dir.resolve("cache"),
            downloadsDir = dir.resolve("downloads"),
        ),
    )

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    private fun file(dir: Path, name: String): Path {
        val path = dir.resolve(name)
        Files.writeString(path, "data")
        if (hasPosix()) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
        return path
    }

    @Test
    fun `allowlisted extension with matching mime is allowed`() = withTemp { dir ->
        val actions = actionsFor(dir)
        assertTrue(actions.isSafeToOpen(file(dir, "photo.png").toFile(), "image/png"))
        assertTrue(actions.isSafeToOpen(file(dir, "photo.jpg").toFile(), "image/jpeg"))
        assertTrue(actions.isSafeToOpen(file(dir, "doc.pdf").toFile(), "application/pdf"))
        assertTrue(actions.isSafeToOpen(file(dir, "notes.txt").toFile(), "text/plain"))
        assertTrue(actions.isSafeToOpen(file(dir, "sheet.xlsx").toFile(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertTrue(actions.isSafeToOpen(file(dir, "arch.zip").toFile(), "application/zip"))
        // Параметр charset у mime и регистр не мешают сопоставлению категории.
        assertTrue(actions.isSafeToOpen(file(dir, "UP.PNG").toFile(), "IMAGE/PNG; charset=binary"))
    }

    @Test
    fun `extension and mime mismatch or blank are rejected`() = withTemp { dir ->
        val actions = actionsFor(dir)
        val png = file(dir, "photo.png").toFile()
        assertFalse(actions.isSafeToOpen(png, "application/pdf"))
        assertFalse(actions.isSafeToOpen(png, "text/plain"))
        assertFalse(actions.isSafeToOpen(png, null))
        assertFalse(actions.isSafeToOpen(png, " "))
        assertFalse(actions.isSafeToOpen(file(dir, "unknown.qqq").toFile(), "application/octet-stream"))
        assertFalse(actions.isSafeToOpen(file(dir, "noext").toFile(), "text/plain"))
    }

    @Test
    fun `dangerous and active content extensions are rejected regardless of mime`() = withTemp { dir ->
        val actions = actionsFor(dir)
        listOf(
            "run.exe" to "application/octet-stream",
            "script.sh" to "text/x-shellscript",
            "page.html" to "text/html",
            "doc.docm" to "application/vnd.ms-word.document.macroEnabled.12",
            "archive.jar" to "application/java-archive",
            "installer.msi" to "application/x-msi",
        ).forEach { (name, mime) ->
            assertFalse(actions.isSafeToOpen(file(dir, name).toFile(), mime), name)
        }
    }

    @Test
    fun `non regular, missing, symlinked and executable files are rejected`() = withTemp { dir ->
        val actions = actionsFor(dir)
        assertFalse(actions.isSafeToOpen(dir.toFile(), "text/plain"))
        assertFalse(actions.isSafeToOpen(dir.resolve("missing.png").toFile(), "image/png"))

        if (!hasPosix()) return@withTemp
        val real = file(dir, "photo.png")
        val link = dir.resolve("link.png")
        Files.createSymbolicLink(link, real)
        assertFalse(actions.isSafeToOpen(link.toFile(), "image/png"))

        val executable = file(dir, "tool.png")
        Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"))
        assertFalse(actions.isSafeToOpen(executable.toFile(), "image/png"))
    }

    @Test
    fun `explicit browser opening allows only cache html files without symlinks or execute bits`() = withTemp { dir ->
        val cache = dir.resolve("cache").also { Files.createDirectories(it) }
        val paths = DesktopPaths(dataDir = dir.resolve("data"), cacheDir = cache, downloadsDir = dir.resolve("downloads"))
        val local = DesktopExternalActions(paths)
        val page = file(cache, "report.html").toFile()
        val htm = file(cache, "old.htm").toFile()
        val xhtml = file(cache, "page.xhtml").toFile()
        val upper = file(cache, "REPORT.HTML").toFile()
        assertTrue(local.isHtmlFileAllowedToOpen(page))
        assertTrue(local.isHtmlFileAllowedToOpen(htm))
        assertTrue(local.isHtmlFileAllowedToOpen(xhtml))
        assertTrue(local.isHtmlFileAllowedToOpen(upper))
        assertFalse(local.isHtmlFileAllowedToOpen(file(dir, "outside.html").toFile()))
        // Соседний каталог с префиксом имени кэша — не кэш: путь сравнивается по компонентам.
        val sibling = dir.resolve("cacheevil").also { Files.createDirectories(it) }
        assertFalse(local.isHtmlFileAllowedToOpen(file(sibling, "page.html").toFile()))
        assertFalse(local.isHtmlFileAllowedToOpen(file(cache, "photo.png").toFile()))
        assertFalse(local.isHtmlFileAllowedToOpen(file(cache, "data.bin").toFile()))
        assertFalse(local.isHtmlFileAllowedToOpen(cache.toFile()))
        assertFalse(local.isHtmlFileAllowedToOpen(cache.resolve("missing.html").toFile()))
        if (hasPosix()) {
            val link = cache.resolve("link.html")
            Files.createSymbolicLink(link, page.toPath())
            assertFalse(local.isHtmlFileAllowedToOpen(link.toFile()))
            val executable = file(cache, "run.html").toFile()
            Files.setPosixFilePermissions(executable.toPath(), PosixFilePermissions.fromString("rwx------"))
            assertFalse(local.isHtmlFileAllowedToOpen(executable))

            // Симлинк-предок внутри кэша тоже не пропускает файл, даже если цель в том же кэше.
            val realDir = cache.resolve("real").also { Files.createDirectories(it) }
            file(realDir, "inner.html")
            val linkedDir = cache.resolve("linked")
            Files.createSymbolicLink(linkedDir, realDir)
            assertFalse(local.isHtmlFileAllowedToOpen(linkedDir.resolve("inner.html").toFile()))

            // Если сам cacheDir подменён симлинком, открытие закрыто.
            val linkedCache = dir.resolve("linked-cache")
            Files.createSymbolicLink(linkedCache, cache)
            val linkedPaths = DesktopPaths(
                dataDir = dir.resolve("data"),
                cacheDir = linkedCache,
                downloadsDir = dir.resolve("downloads"),
            )
            assertFalse(DesktopExternalActions(linkedPaths).isHtmlFileAllowedToOpen(page))
        }
    }

    @Test
    fun `openHtmlInBrowser returns false for unsuitable cached files`() = withTemp { dir ->
        val cache = dir.resolve("cache").also { Files.createDirectories(it) }
        val paths = DesktopPaths(dataDir = dir.resolve("data"), cacheDir = cache, downloadsDir = dir.resolve("downloads"))
        val local = DesktopExternalActions(paths)
        val outsideHtml = file(dir, "outside.html").toFile()
        val cachedPng = DesktopCachedFile(file(cache, "photo.png").toFile())
        val cachedMissing = DesktopCachedFile(cache.resolve("missing.html").toFile())
        val foreign = object : CachedFile {}

        runTest {
            assertFalse(local.openHtmlInBrowser(DesktopCachedFile(outsideHtml), "text/html"))
            assertFalse(local.openHtmlInBrowser(cachedPng, "image/png"))
            assertFalse(local.openHtmlInBrowser(cachedMissing, "text/html"))
            assertFalse(local.openHtmlInBrowser(foreign, "text/html"))
        }
    }
}
