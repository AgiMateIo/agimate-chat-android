package ru.agimate.mobile.core.share

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import ru.agimate.mobile.core.platform.UploadSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopUploadSourceTest {

    private inline fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("agimate-upload-source-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    @Test
    fun `reads name mime size and bytes of a regular file`() = runTest {
        withTempDir { dir ->
            // Настоящий минимальный PNG: и расширение, и содержимое говорят одно и то же, поэтому
            // результат content-probe не зависит от ОС.
            val bytes = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
            )
            val png = dir.resolve("photo.png")
            Files.write(png, bytes)

            val source: UploadSource = DesktopUploadSource(png)
            assertEquals("photo.png", source.name)
            assertEquals(bytes.size.toLong(), source.sizeBytes)
            assertContentEquals(bytes, source.readBytes())
            assertEquals("image/png", source.mime)

            // Известное расширение обязано давать непустой mime, даже если ОС его не опознала:
            // тогда срабатывает запасное определение по имени.
            val txt = dir.resolve("note.txt")
            Files.writeString(txt, "hello")
            val textSource = DesktopUploadSource(txt)
            assertNotNull(textSource.mime)
            assertTrue(textSource.mime.isNotBlank())
            assertEquals("text/plain", textSource.mime)
        }
    }

    @Test
    fun `symlink and directory are rejected on read`() = runTest {
        withTempDir { dir ->
            val dirSource = DesktopUploadSource(dir)
            assertFailsWith<IOException> { dirSource.readBytes() }

            val missing = DesktopUploadSource(dir.resolve("missing.txt"))
            assertFailsWith<IOException> { missing.readBytes() }

            // Симлинк на обычный файл тоже не читается.
            if (!hasPosix()) return@withTempDir
            val real = dir.resolve("real.txt")
            Files.writeString(real, "real")
            val link = dir.resolve("link.txt")
            Files.createSymbolicLink(link, real)
            val linked = DesktopUploadSource(link)
            assertFailsWith<IOException> { linked.readBytes() }
        }
    }

    @Test
    fun `size of missing or non-regular file is zero`() {
        withTempDir { dir ->
            val missing = DesktopUploadSource(dir.resolve("missing.txt"))
            assertEquals(0L, missing.sizeBytes)
            assertEquals("missing.txt", missing.name)

            val dirSource = DesktopUploadSource(dir)
            assertEquals(0L, dirSource.sizeBytes)
            assertEquals(dir.fileName.toString(), dirSource.name)

            if (!hasPosix()) return@withTempDir
            val real = dir.resolve("real.txt")
            Files.writeString(real, "data")
            val link = dir.resolve("link.txt")
            Files.createSymbolicLink(link, real)
            val linked = DesktopUploadSource(link)
            assertEquals(0L, linked.sizeBytes)
            assertEquals("link.txt", linked.name)
        }
    }
}
