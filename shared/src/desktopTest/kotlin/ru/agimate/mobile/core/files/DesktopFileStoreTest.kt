package ru.agimate.mobile.core.files

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.DesktopPaths
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopFileStoreTest {

    private fun store(paths: DesktopPaths, body: ByteArray = "hello".toByteArray()): DesktopFileStore {
        val downloader = FileDownloader(
            mockClient({ respond(ByteReadChannel(body), HttpStatusCode.OK) }),
        )
        return DesktopFileStore(downloader, paths)
    }

    private fun withStore(
        body: ByteArray = "hello".toByteArray(),
        block: suspend (DesktopFileStore, DesktopPaths, Path) -> Unit,
    ) = runTest {
        val temp = Files.createTempDirectory("agimate-filestore-test-")
        try {
            val paths = DesktopPaths(
                dataDir = temp.resolve("data"),
                cacheDir = temp.resolve("cache"),
                downloadsDir = temp.resolve("downloads"),
            )
            block(store(paths, body), paths, temp)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    private fun cacheKey(file: RemoteFile): String {
        val address = file.url.substringBefore('?')
        val version = file.version?.toString()
            ?: file.url.substringAfter('?', "").split('&')
                .firstOrNull { it.startsWith("v=") }
                ?.removePrefix("v=")
            ?: address
        return "${file.id ?: address}@$version".hashCode().toUInt().toString(16)
    }

    @Test
    fun `cache stores downloaded file privately in cache dir`() = withStore { store, paths, _ ->
        val remote = RemoteFile(
            id = "f1",
            url = "https://files.example/agf_1?sig=x",
            name = "photo.png",
            mime = "image/png",
        )
        val cached = store.cache(remote)

        assertIs<DesktopCachedFile>(cached)
        val file = cached.file.toPath()
        assertTrue(file.startsWith(paths.cacheDir))
        assertEquals("photo.png", file.fileName.toString())
        assertEquals("hello", Files.readString(file))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS),
            )
        }

        // clear() стирает кэш, но не сохранённые человеком файлы.
        val saved = RemoteFile(
            id = "f2",
            url = "https://files.example/agf_2",
            name = "doc.txt",
            mime = "text/plain",
        )
        assertEquals(SavedTo.DOWNLOADS, store.save(saved))

        store.clear()

        assertFalse(Files.exists(paths.cacheDir, LinkOption.NOFOLLOW_LINKS))
        assertTrue(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS).not())
        val downloads = Files.list(paths.downloadsDir).use { it.toList() }
        assertEquals(listOf("doc.txt"), downloads.map { it.fileName.toString() })
        assertEquals("hello", Files.readString(downloads.single()))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(downloads.single(), LinkOption.NOFOLLOW_LINKS),
            )
        }
    }

    @Test
    fun `save writes images and documents into downloads dir with unique names`() = withStore { store, paths, _ ->
        val image = RemoteFile(
            id = "img",
            url = "https://files.example/img",
            name = "photo.png",
            mime = "image/png",
        )
        val doc = RemoteFile(
            id = "doc",
            url = "https://files.example/doc",
            name = "doc.txt",
            mime = "text/plain",
        )

        // Галереи на desktop нет: картинки тоже ложатся в Downloads.
        assertEquals(SavedTo.DOWNLOADS, store.save(image))
        assertEquals(SavedTo.DOWNLOADS, store.save(image))
        assertEquals(SavedTo.DOWNLOADS, store.save(doc))

        val files = Files.list(paths.downloadsDir).use { it.toList() }
        assertEquals(
            setOf("photo.png", "photo (2).png", "doc.txt"),
            files.map { it.fileName.toString() }.toSet(),
        )
        files.forEach { file ->
            assertTrue(file.startsWith(paths.downloadsDir))
            assertEquals("hello", Files.readString(file))
            if (hasPosix()) {
                assertEquals(
                    PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS),
                )
            }
        }

        store.clear()

        // Сохранённое переживает очистку кэша.
        assertEquals(3, Files.list(paths.downloadsDir).use { it.toList() }.size)
    }

    @Test
    fun `save works when downloads parent is a symlink`() = runTest {
        val temp = Files.createTempDirectory("agimate-filestore-link-test-")
        try {
            val realDownloads = temp.resolve("real-downloads")
            Files.createDirectory(realDownloads)
            val downloadsLink = temp.resolve("Downloads")
            if (runCatching { Files.createSymbolicLink(downloadsLink, realDownloads) }.isFailure) {
                return@runTest
            }
            val paths = DesktopPaths(
                dataDir = temp.resolve("data"),
                cacheDir = temp.resolve("cache"),
                downloadsDir = downloadsLink.resolve("AgiMate"),
            )
            val remote = RemoteFile(
                id = "doc",
                url = "https://files.example/doc",
                name = "doc.txt",
                mime = "text/plain",
            )

            assertEquals(SavedTo.DOWNLOADS, store(paths).save(remote))

            val saved = realDownloads.resolve("AgiMate").resolve("doc.txt")
            assertTrue(Files.isRegularFile(saved, LinkOption.NOFOLLOW_LINKS))
            assertEquals("hello", Files.readString(saved))
            assertTrue(Files.isSymbolicLink(downloadsLink))
            if (hasPosix()) {
                assertEquals(
                    PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(saved, LinkOption.NOFOLLOW_LINKS),
                )
            }
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `cache rejects symlinked cache path`() = withStore { store, paths, temp ->
        val remote = RemoteFile(
            id = "f1",
            url = "https://files.example/agf_1?sig=x",
            name = "photo.png",
            mime = "image/png",
        )
        val slotName = cacheKey(remote)
        val created = runCatching {
            Files.createDirectories(paths.cacheDir)
            if (hasPosix()) {
                Files.setPosixFilePermissions(
                    paths.cacheDir,
                    PosixFilePermissions.fromString("rwx------"),
                )
            }
            val outsideSlot = temp.resolve("outside-slot")
            Files.createDirectory(outsideSlot)
            Files.createSymbolicLink(paths.cacheDir.resolve(slotName), outsideSlot)
        }.isSuccess
        if (!created) return@withStore

        assertFailsWith<ApiException.Malformed> { store.cache(remote) }
        assertTrue(Files.isSymbolicLink(paths.cacheDir.resolve(slotName)))
        assertTrue(Files.list(temp.resolve("outside-slot")).use { it.toList() }.isEmpty())
    }

    @Test
    fun `cache rejects symlinked cache target`() = withStore { store, paths, temp ->
        val remote = RemoteFile(
            id = "f1",
            url = "https://files.example/agf_1?sig=x",
            name = "photo.png",
            mime = "image/png",
        )
        val created = runCatching {
            val slot = paths.cacheDir.resolve(cacheKey(remote))
            Files.createDirectories(slot)
            if (hasPosix()) {
                Files.setPosixFilePermissions(
                    paths.cacheDir,
                    PosixFilePermissions.fromString("rwx------"),
                )
                Files.setPosixFilePermissions(
                    slot,
                    PosixFilePermissions.fromString("rwx------"),
                )
            }
            val outside = temp.resolve("outside-photo.png")
            Files.writeString(outside, "outside")
            Files.createSymbolicLink(slot.resolve("photo.png"), outside)
        }.isSuccess
        if (!created) return@withStore

        val outside = temp.resolve("outside-photo.png")
        val slot = paths.cacheDir.resolve(cacheKey(remote))
        assertFailsWith<ApiException.Malformed> { store.cache(remote) }
        assertEquals("outside", Files.readString(outside))
        assertTrue(Files.isSymbolicLink(slot.resolve("photo.png")))
    }

    @Test
    fun `cache reuses ready file and keeps distinct names under one key`() = runTest {
        val temp = Files.createTempDirectory("agimate-filestore-key-test-")
        try {
            val paths = DesktopPaths(
                dataDir = temp.resolve("data"),
                cacheDir = temp.resolve("cache"),
                downloadsDir = temp.resolve("downloads"),
            )
            val client = mockClient({ respond(ByteReadChannel("hello"), HttpStatusCode.OK) })
            val store = DesktopFileStore(FileDownloader(client), paths)
            val first = RemoteFile(
                id = "same-id",
                url = "https://files.example/agf_1?v=7",
                name = "photo.png",
                mime = "image/png",
            )

            val cachedFirst = store.cache(first) as DesktopCachedFile
            val cachedAgain = store.cache(first) as DesktopCachedFile
            assertEquals(cachedFirst.file, cachedAgain.file)
            assertEquals(1, capturedRequests(client).size)

            // Тот же ключ (id + версия), но другое имя файла — свой файл в том же слоте.
            val renamed = first.copy(name = "second.png")
            val cachedRenamed = store.cache(renamed) as DesktopCachedFile
            assertEquals(cachedFirst.file.parentFile, cachedRenamed.file.parentFile)
            assertEquals("second.png", cachedRenamed.file.name)
            assertEquals("hello", Files.readString(cachedRenamed.file.toPath()))
            assertEquals(2, capturedRequests(client).size)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `download refusal is not masked as malformed`() = withStore { _, paths, _ ->
        val failing = DesktopFileStore(
            FileDownloader(mockClient({ respond("", HttpStatusCode.Forbidden) })),
            paths,
        )
        val remote = RemoteFile(
            id = "f1",
            url = "https://files.example/agf_1",
            name = "photo.png",
            mime = "image/png",
        )

        val error = assertFailsWith<ApiException.Forbidden> { failing.cache(remote) }
        assertEquals("file link 403", error.message)
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
}
