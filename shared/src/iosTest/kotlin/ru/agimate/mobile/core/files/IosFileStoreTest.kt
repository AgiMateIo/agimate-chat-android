@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.files

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.dataWithContentsOfURL
import platform.posix.memcpy
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class IosFileStoreTest {

    private fun withStore(
        body: ByteArray = "hello".encodeToByteArray(),
        photoResult: Boolean = true,
        block: suspend (IosFileStore, IosPaths, FakePhotoSaver, HttpClient) -> Unit,
    ) = runTest {
        val root = (NSTemporaryDirectory() + "agimate-filestore-test-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(root)
        try {
            val paths = IosPaths(
                cacheDir = NSURL.fileURLWithPath((root / "agim-cache").toString()),
                documentsDir = NSURL.fileURLWithPath((root / "agim-docs").toString()),
            )
            val client = mockClient({ respond(ByteReadChannel(body), HttpStatusCode.OK) })
            val saver = FakePhotoSaver(photoResult)
            block(IosFileStore(FileDownloader(client), paths, saver), paths, saver, client)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(root, mustExist = false) }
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
    fun `cache stores downloaded file under key and reuses it`() = withStore { store, paths, _, client ->
        val remote = RemoteFile(
            id = "f1",
            url = "https://files.example/agf_1?sig=x",
            name = "photo.png",
            mime = "image/png",
        )
        val cached = store.cache(remote)

        assertIs<IosCachedFile>(cached)
        val path = cached.url.path!!
        val cacheRoot = paths.cacheDir.path!!
        assertTrue(path.startsWith(cacheRoot + "/"), path)
        assertEquals("$cacheRoot/${cacheKey(remote)}/photo.png", path)
        assertEquals("hello", FileSystem.SYSTEM.read(path.toPath()) { readUtf8() })

        val again = store.cache(remote)
        assertIs<IosCachedFile>(again)
        assertEquals(path, again.url.path)
        assertEquals(1, capturedRequests(client).size)
    }

    @Test
    fun `clear removes cache and camera but keeps documents`() = withStore { store, paths, _, _ ->
        val cacheRoot = paths.cacheDir.path!!.toPath()
        val cameraDir = cacheRoot / "camera"
        FileSystem.SYSTEM.createDirectories(cameraDir)
        FileSystem.SYSTEM.write(cameraDir / "IMG_test.jpg") { write("jpeg".encodeToByteArray()) }
        val docsRoot = paths.documentsDir.path!!.toPath()
        FileSystem.SYSTEM.createDirectories(docsRoot)
        FileSystem.SYSTEM.write(docsRoot / "doc.txt") { write("hello".encodeToByteArray()) }

        store.clear()

        assertFalse(FileSystem.SYSTEM.exists(cacheRoot))
        assertFalse(FileSystem.SYSTEM.exists(cameraDir))
        assertFalse(FileSystem.SYSTEM.exists(cameraDir / "IMG_test.jpg"))
        assertTrue(FileSystem.SYSTEM.exists(docsRoot / "doc.txt"))
        assertEquals("hello", FileSystem.SYSTEM.read(docsRoot / "doc.txt") { readUtf8() })
    }

    @Test
    fun `save image goes to gallery through photo saver`() = withStore { store, paths, saver, client ->
        val image = RemoteFile(
            id = "img",
            url = "https://files.example/img",
            name = "photo.png",
            mime = "image/png",
        )

        assertEquals(SavedTo.GALLERY, store.save(image))

        assertEquals(1, saver.calls.size)
        assertEquals("hello", saver.contents.single())
        val tempPath = saver.calls.single().path!!
        assertTrue(tempPath.startsWith(paths.cacheDir.path!! + "/"), tempPath)
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath(tempPath))
        assertEquals(1, capturedRequests(client).size)
    }

    @Test
    fun `save image denial is malformed and temp file is removed`() = withStore(photoResult = false) { store, _, saver, _ ->
        val image = RemoteFile(
            id = "img",
            url = "https://files.example/img",
            name = "photo.png",
            mime = "image/png",
        )

        val failure = runCatching { store.save(image) }.exceptionOrNull()

        assertIs<ApiException.Malformed>(failure)
        assertEquals("photo library denied", failure.message)
        assertEquals(1, saver.calls.size)
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath(saver.calls.single().path!!))
    }

    @Test
    fun `save document writes unique names and survives clear`() = withStore { store, paths, _, _ ->
        val doc = RemoteFile(
            id = "doc",
            url = "https://files.example/doc",
            name = "doc.txt",
            mime = "text/plain",
        )

        assertEquals(SavedTo.DOCUMENTS, store.save(doc))
        assertEquals(SavedTo.DOCUMENTS, store.save(doc))

        val docsRoot = paths.documentsDir.path!!.toPath()
        assertEquals("hello", FileSystem.SYSTEM.read(docsRoot / "doc.txt") { readUtf8() })
        assertEquals("hello", FileSystem.SYSTEM.read(docsRoot / "doc (2).txt") { readUtf8() })

        store.clear()

        assertEquals("hello", FileSystem.SYSTEM.read(docsRoot / "doc.txt") { readUtf8() })
        assertEquals("hello", FileSystem.SYSTEM.read(docsRoot / "doc (2).txt") { readUtf8() })
    }

    @Test
    fun `download refusal is not wrapped as malformed`() = runTest {
        val root = (NSTemporaryDirectory() + "agimate-filestore-refusal-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(root)
        try {
            val paths = IosPaths(
                cacheDir = NSURL.fileURLWithPath((root / "cache").toString()),
                documentsDir = NSURL.fileURLWithPath((root / "docs").toString()),
            )
            val remote = RemoteFile(
                id = "f1",
                url = "https://files.example/agf_1",
                name = "photo.png",
                mime = "image/png",
            )

            val notFound = runCatching {
                IosFileStore(
                    FileDownloader(mockClient({ respond("", HttpStatusCode.NotFound) })),
                    paths,
                    FakePhotoSaver(),
                ).cache(remote)
            }.exceptionOrNull()
            assertIs<ApiException.NotFound>(notFound)

            val forbidden = runCatching {
                IosFileStore(
                    FileDownloader(mockClient({ respond("", HttpStatusCode.Forbidden) })),
                    paths,
                    FakePhotoSaver(),
                ).cache(remote)
            }.exceptionOrNull()
            assertIs<ApiException.Forbidden>(forbidden)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(root, mustExist = false) }
        }
    }

    @Test
    fun `download io error is wrapped as malformed`() = runTest {
        val root = (NSTemporaryDirectory() + "agimate-filestore-io-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(root)
        try {
            val paths = IosPaths(
                cacheDir = NSURL.fileURLWithPath((root / "cache").toString()),
                documentsDir = NSURL.fileURLWithPath((root / "docs").toString()),
            )
            val store = IosFileStore(
                FileDownloader(mockClient({ throw IOException("network broken") })),
                paths,
                FakePhotoSaver(),
            )
            val remote = RemoteFile(
                id = "f1",
                url = "https://files.example/agf_1",
                name = "photo.png",
                mime = "image/png",
            )

            val failure = runCatching { store.cache(remote) }.exceptionOrNull()

            assertIs<ApiException.Malformed>(failure)
            assertEquals("network broken", failure.message)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(root, mustExist = false) }
        }
    }

    @Test
    fun `filesystem io error is wrapped as malformed`() = runTest {
        val root = (NSTemporaryDirectory() + "agimate-filestore-fs-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(root)
        try {
            val notADirectory = root / "not-a-dir"
            FileSystem.SYSTEM.write(notADirectory) { write("x".encodeToByteArray()) }
            val paths = IosPaths(
                cacheDir = NSURL.fileURLWithPath(notADirectory.toString()),
                documentsDir = NSURL.fileURLWithPath((root / "docs").toString()),
            )
            val store = IosFileStore(
                FileDownloader(mockClient({ respond(ByteReadChannel("hello"), HttpStatusCode.OK) })),
                paths,
                FakePhotoSaver(),
            )
            val remote = RemoteFile(
                id = "f1",
                url = "https://files.example/agf_1",
                name = "photo.png",
                mime = "image/png",
            )

            val failure = runCatching { store.cache(remote) }.exceptionOrNull()

            assertIs<ApiException.Malformed>(failure)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(root, mustExist = false) }
        }
    }

    private class FakePhotoSaver(private val result: Boolean = true) : IosPhotoSaver {
        val calls = mutableListOf<NSURL>()
        val contents = mutableListOf<String?>()

        override suspend fun saveImage(fileUrl: NSURL): Boolean {
            calls += fileUrl
            contents += NSData.dataWithContentsOfURL(fileUrl)?.toByteArray()?.decodeToString()
            return result
        }

        private fun NSData.toByteArray(): ByteArray {
            val size = length.toInt()
            if (size == 0) return ByteArray(0)
            val source = bytes ?: return ByteArray(size)
            return ByteArray(size).also { bytes ->
                bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), source, length) }
            }
        }
    }
}
