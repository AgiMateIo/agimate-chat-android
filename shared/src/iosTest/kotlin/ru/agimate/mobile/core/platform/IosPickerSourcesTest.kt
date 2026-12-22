@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSURL
import ru.agimate.mobile.core.share.IosUploadSource
import ru.agimate.mobile.core.share.iosSourcesFromUrls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class IosPickerSourcesTest {

    @Test
    fun `empty selection gives no sources`() {
        assertTrue(iosSourcesFromUrls(emptyList()).isEmpty())
    }

    @Test
    fun `directories and missing urls are skipped`() {
        val dir = (NSTemporaryDirectory() + "agimate-picker-test-" + NSUUID().UUIDString).toPath()
        FileSystem.SYSTEM.createDirectories(dir)
        try {
            val first = dir / "first.txt"
            val second = dir / "second.png"
            FileSystem.SYSTEM.write(first) { write("one".encodeToByteArray()) }
            FileSystem.SYSTEM.write(second) { write(byteArrayOf(1, 2)) }
            val folder = dir / "folder"
            FileSystem.SYSTEM.createDirectories(folder)

            val sources = iosSourcesFromUrls(
                listOf(
                    NSURL.fileURLWithPath(first.toString()),
                    NSURL.fileURLWithPath(folder.toString()),
                    NSURL.fileURLWithPath((dir / "absent.bin").toString()),
                    NSURL.fileURLWithPath(second.toString()),
                ),
            )

            assertEquals(listOf("first.txt", "second.png"), sources.map { it.name })
            sources.forEach { assertIs<IosUploadSource>(it) }
            assertEquals(2L, sources.last().sizeBytes)
        } finally {
            runCatching { FileSystem.SYSTEM.deleteRecursively(dir, mustExist = false) }
        }
    }
}
