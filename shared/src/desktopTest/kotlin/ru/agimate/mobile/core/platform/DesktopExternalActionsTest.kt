package ru.agimate.mobile.core.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopExternalActionsTest {

    private val actions = DesktopExternalActions()

    private inline fun withTemp(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("agimate-external-actions-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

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
}
