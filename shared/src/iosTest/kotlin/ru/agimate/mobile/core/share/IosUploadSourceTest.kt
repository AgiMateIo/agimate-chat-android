@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.share

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSURL
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosUploadSourceTest {

    @Test
    fun `metadata and bytes are read from file url`() = runTest {
        withTempDir { dir ->
            val file = dir / "doc.bin"
            FileSystem.SYSTEM.write(file) { write(byteArrayOf(1, 2, 3)) }

            val source = IosUploadSource(NSURL.fileURLWithPath(file.toString()))

            assertEquals("doc.bin", source.name)
            assertEquals(3L, source.sizeBytes)
            assertContentEquals(byteArrayOf(1, 2, 3), source.readBytes())
        }
    }

    @Test
    fun `missing file read throws io exception`() = runTest {
        withTempDir { dir ->
            val missing = NSURL.fileURLWithPath((dir / "missing.bin").toString())

            val failure = runCatching { IosUploadSource(missing).readBytes() }.exceptionOrNull()

            assertIs<IOException>(failure)
            assertEquals(0L, IosUploadSource(missing).sizeBytes)
        }
    }

    @Test
    fun `mime is derived from extension`() = runTest {
        withTempDir { dir ->
            val file = dir / "note.txt"
            FileSystem.SYSTEM.write(file) { write("hello".encodeToByteArray()) }

            val mime = IosUploadSource(NSURL.fileURLWithPath(file.toString())).mime

            assertNotNull(mime)
            assertTrue(mime.startsWith("text/"), "unexpected mime: $mime")
        }
    }

    @Test
    fun `sources from urls keep only regular files`() = runTest {
        withTempDir { dir ->
            val regular = dir / "doc.bin"
            FileSystem.SYSTEM.write(regular) { write(byteArrayOf(1)) }
            val folder = dir / "folder"
            FileSystem.SYSTEM.createDirectories(folder)

            val sources = iosSourcesFromUrls(
                listOf(
                    NSURL.fileURLWithPath(regular.toString()),
                    NSURL.fileURLWithPath((dir / "missing.bin").toString()),
                    NSURL.fileURLWithPath(folder.toString()),
                ),
            )

            assertEquals(1, sources.size)
            assertEquals("doc.bin", sources.single().name)
        }
    }

    private suspend fun withTempDir(block: suspend (Path) -> Unit) {
        val dir = (NSTemporaryDirectory() + "agimate-upload-test-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            block(dir)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(dir, mustExist = false) }
        }
    }
}
