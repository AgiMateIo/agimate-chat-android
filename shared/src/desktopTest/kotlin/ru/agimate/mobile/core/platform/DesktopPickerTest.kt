package ru.agimate.mobile.core.platform

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class DesktopPickerTest {

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    @Test
    fun `pick sources keeps only regular non-symlink files`() = runTest {
        val dir = Files.createTempDirectory("agimate-picker-test-")
        try {
            val bytes = byteArrayOf(9, 8, 7)
            val regular = dir.resolve("doc.bin")
            Files.write(regular, bytes)
            val subdir = dir.resolve("folder")
            Files.createDirectory(subdir)
            val missing = dir.resolve("missing.bin")

            val sources = desktopPickSources(
                arrayOf(regular.toFile(), subdir.toFile(), missing.toFile()),
            )
            assertEquals(1, sources.size)
            assertEquals("doc.bin", sources[0].name)
            assertContentEquals(bytes, sources[0].readBytes())

            // Симлинк на обычный файл отсекается; на Windows без прав на симлинки проверка не идёт.
            if (!hasPosix()) return@runTest
            val link = dir.resolve("link.bin")
            Files.createSymbolicLink(link, regular)
            val withLink = desktopPickSources(arrayOf(regular.toFile(), link.toFile()))
            assertEquals(listOf("doc.bin"), withLink.map { it.name })
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `pick sources of empty selection is empty`() {
        assertEquals(emptyList(), desktopPickSources(emptyArray()))
    }

    @Test
    fun `malformed file path is skipped instead of failing the selection`() {
        val dir = Files.createTempDirectory("agimate-picker-invalid-test-")
        try {
            val regular = dir.resolve("doc.bin")
            Files.write(regular, byteArrayOf(1))
            val malformed = File("\u0000")

            val sources = desktopPickSources(arrayOf(malformed, regular.toFile()))

            assertEquals(listOf("doc.bin"), sources.map { it.name })
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
