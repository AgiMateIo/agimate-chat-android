package ru.agimate.mobile.core.platform

import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.UserPrincipal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopFileSecurityTest {

    private fun withTemp(block: (Path, UserPrincipal) -> Unit) {
        val temp = Files.createTempDirectory("agimate-security-test-")
        try {
            val owner = Files.getOwner(temp, LinkOption.NOFOLLOW_LINKS)
            block(temp, owner)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `ensurePrivateDir creates directory with owner-only permissions`() = withTemp { temp, owner ->
        val dir = temp.resolve("private")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)
        assertTrue(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rwx------"),
                Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS),
            )
        }

        // Повторный вызов идемпотентен.
        DesktopFileSecurity.ensurePrivateDir(dir, owner)
        assertTrue(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))

        if (hasPosix()) {
            // Существующий слишком широкий каталог сужается до 0700.
            val wide = temp.resolve("wide")
            Files.createDirectory(
                wide,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")),
            )
            DesktopFileSecurity.ensurePrivateDir(wide, owner)
            assertEquals(
                PosixFilePermissions.fromString("rwx------"),
                Files.getPosixFilePermissions(wide, LinkOption.NOFOLLOW_LINKS),
            )

            // verifyPrivateDir на таком каталоге бросает и права не чинит.
            Files.setPosixFilePermissions(wide, PosixFilePermissions.fromString("rwxr-xr-x"))
            assertFailsWith<Exception> { DesktopFileSecurity.verifyPrivateDir(wide, owner) }
            assertEquals(
                PosixFilePermissions.fromString("rwxr-xr-x"),
                Files.getPosixFilePermissions(wide, LinkOption.NOFOLLOW_LINKS),
            )
        }

        // Отсутствующий и не-каталог для чтения отвергаются, чтение каталогов не создаёт.
        val missing = temp.resolve("missing")
        assertFailsWith<Exception> { DesktopFileSecurity.verifyPrivateDir(missing, owner) }
        assertFalse(Files.exists(missing, LinkOption.NOFOLLOW_LINKS))
        val file = temp.resolve("not-a-dir")
        Files.writeString(file, "x")
        assertFailsWith<Exception> { DesktopFileSecurity.verifyPrivateDir(file, owner) }
        assertFailsWith<Exception> { DesktopFileSecurity.ensurePrivateDir(file, owner) }
    }

    @Test
    fun `missing ancestors are created owner-only too`() = withTemp { temp, owner ->
        val dir = temp.resolve("a").resolve("b").resolve("private")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)

        assertTrue(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
        if (hasPosix()) {
            val expected = PosixFilePermissions.fromString("rwx------")
            listOf(temp.resolve("a"), temp.resolve("a/b"), dir).forEach { created ->
                assertEquals(
                    expected,
                    Files.getPosixFilePermissions(created, LinkOption.NOFOLLOW_LINKS),
                    "created ancestor: $created",
                )
            }
        }
    }

    @Test
    fun `owner-only acl rejects foreign entries, denies and empty acl`() {
        val owner = object : UserPrincipal {
            override fun getName(): String = "owner"
        }
        val foreign = object : UserPrincipal {
            override fun getName(): String = "foreign"
        }
        fun entry(type: AclEntryType, principal: UserPrincipal): AclEntry =
            AclEntry.newBuilder()
                .setType(type)
                .setPrincipal(principal)
                .setPermissions(AclEntryPermission.READ_DATA)
                .build()

        assertTrue(DesktopFileSecurity.aclIsOwnerOnly(listOf(entry(AclEntryType.ALLOW, owner)), owner))
        assertFalse(DesktopFileSecurity.aclIsOwnerOnly(emptyList(), owner))
        assertFalse(DesktopFileSecurity.aclIsOwnerOnly(listOf(entry(AclEntryType.ALLOW, foreign)), owner))
        assertFalse(DesktopFileSecurity.aclIsOwnerOnly(listOf(entry(AclEntryType.DENY, owner)), owner))
        assertFalse(DesktopFileSecurity.aclIsOwnerOnly(listOf(entry(AclEntryType.DENY, foreign)), owner))
        assertFalse(
            DesktopFileSecurity.aclIsOwnerOnly(
                listOf(entry(AclEntryType.ALLOW, owner), entry(AclEntryType.ALLOW, foreign)),
                owner,
            ),
        )
    }

    @Test
    fun `homeOwner follows user home and fails closed on invalid property`() {
        val original = System.getProperty("user.home")
        val temp = Files.createTempDirectory("agimate-home-owner-test-")
        try {
            val owner = Files.getOwner(temp, LinkOption.NOFOLLOW_LINKS)
            System.setProperty("user.home", temp.toString())
            assertEquals(owner, DesktopFileSecurity.homeOwner())

            System.setProperty("user.home", "relative/home")
            assertNull(DesktopFileSecurity.homeOwner())
            System.setProperty("user.home", " ")
            assertNull(DesktopFileSecurity.homeOwner())
            System.setProperty("user.home", "bad\u0000path")
            assertNull(DesktopFileSecurity.homeOwner())
        } finally {
            if (original == null) System.clearProperty("user.home") else System.setProperty("user.home", original)
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `symlinked directory is rejected`() = withTemp { temp, owner ->
        val real = temp.resolve("real")
        Files.createDirectory(real)
        DesktopFileSecurity.ensurePrivateDir(real, owner)
        val link = temp.resolve("link")
        if (runCatching { Files.createSymbolicLink(link, real) }.isFailure) return@withTemp

        assertFailsWith<Exception> { DesktopFileSecurity.ensurePrivateDir(link, owner) }
        assertTrue(Files.isSymbolicLink(link))

        assertFailsWith<Exception> { DesktopFileSecurity.verifyPrivateDir(link, owner) }
        assertTrue(Files.isSymbolicLink(link))

        // Симлинк в управляемом родителе тоже отвергается.
        val child = link.resolve("child")
        assertFailsWith<Exception> {
            DesktopFileSecurity.ensurePrivateDir(child, owner, parentIsManaged = true)
        }
        assertFailsWith<Exception> {
            DesktopFileSecurity.verifyPrivateDir(child, owner, parentIsManaged = true)
        }
        assertTrue(Files.isSymbolicLink(link))
        assertFalse(Files.exists(child, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun `unmanaged symlinked parent is allowed`() = withTemp { temp, owner ->
        val real = temp.resolve("real-downloads")
        Files.createDirectory(real)
        val link = temp.resolve("Downloads")
        if (runCatching { Files.createSymbolicLink(link, real) }.isFailure) return@withTemp

        // ~/Downloads — чужой каталог и может быть симлинком: его проверка не должна ломать запись.
        val downloads = link.resolve("AgiMate")
        DesktopFileSecurity.ensurePrivateDir(downloads, owner)
        assertTrue(Files.isDirectory(real.resolve("AgiMate"), LinkOption.NOFOLLOW_LINKS))
        assertTrue(Files.isSymbolicLink(link))
        DesktopFileSecurity.verifyPrivateDir(downloads, owner)
    }

    @Test
    fun `writePrivateAtomically writes owner-only file and replaces content`() = withTemp { temp, owner ->
        val dir = temp.resolve("data")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)
        val target = dir.resolve("settings")

        DesktopFileSecurity.writePrivateAtomically(target, owner) { it.write("first".toByteArray()) }
        assertEquals("first", Files.readString(target))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS),
            )
        }

        DesktopFileSecurity.writePrivateAtomically(target, owner) { it.write("second".toByteArray()) }
        assertEquals("second", Files.readString(target))
        Files.list(dir).use { entries ->
            assertEquals(listOf(target), entries.toList())
        }

        // Симлинк-цель отвергается, файл по ссылке не тронут.
        val outside = temp.resolve("outside.txt")
        Files.writeString(outside, "outside")
        val linkedTarget = dir.resolve("linked")
        if (runCatching { Files.createSymbolicLink(linkedTarget, outside) }.isSuccess) {
            assertFailsWith<Exception> {
                DesktopFileSecurity.writePrivateAtomically(linkedTarget, owner) { it.write("evil".toByteArray()) }
            }
            assertEquals("outside", Files.readString(outside))
            assertTrue(Files.isSymbolicLink(linkedTarget))
            Files.list(dir).use { entries ->
                assertEquals(setOf(target, linkedTarget), entries.toList().toSet())
            }
        }
    }

    @Test
    fun `foreign owner or loose permissions are rejected on read`() = withTemp { temp, owner ->
        val dir = temp.resolve("data")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)
        val target = dir.resolve("secret")
        Files.writeString(target, "secret")
        if (hasPosix()) {
            Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-------"))
        }

        assertEquals(
            "secret",
            assertNotNull(DesktopFileSecurity.readPrivateFile(target, owner, listOf(dir))).decodeToString(),
        )

        if (hasPosix()) {
            // Слишком широкие права файла — отказ, содержимое не возвращается.
            Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r--r--"))
            assertFailsWith<Exception> {
                DesktopFileSecurity.readPrivateFile(target, owner, listOf(dir))
            }
            Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-------"))

            // Слишком широкие права каталога — отказ.
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"))
            assertFailsWith<Exception> {
                DesktopFileSecurity.readPrivateFile(target, owner, listOf(dir))
            }
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
        }

        // Чужой ожидаемый владелец — отказ.
        val foreignOwner = object : UserPrincipal {
            override fun getName(): String = "agimate-foreign-user"
        }
        assertFailsWith<Exception> {
            DesktopFileSecurity.readPrivateFile(target, foreignOwner, listOf(dir))
        }

        // Симлинк-файл не читается, даже если лежит в правильном каталоге.
        val outside = temp.resolve("outside")
        Files.writeString(outside, "outside")
        if (hasPosix()) {
            Files.setPosixFilePermissions(outside, PosixFilePermissions.fromString("rw-------"))
        }
        val linked = dir.resolve("linked")
        if (runCatching { Files.createSymbolicLink(linked, outside) }.isSuccess) {
            assertFailsWith<Exception> {
                DesktopFileSecurity.readPrivateFile(linked, owner, listOf(dir))
            }
        }

        if (hasPosix()) {
            // Каталог по умолчанию (родитель цели) с широкими правами тоже отвергается.
            val otherDir = temp.resolve("other")
            Files.createDirectory(otherDir)
            Files.setPosixFilePermissions(otherDir, PosixFilePermissions.fromString("rwxr-xr-x"))
            val otherFile = otherDir.resolve("secret")
            Files.writeString(otherFile, "secret")
            Files.setPosixFilePermissions(otherFile, PosixFilePermissions.fromString("rw-------"))
            assertFailsWith<Exception> {
                DesktopFileSecurity.readPrivateFile(otherFile, owner)
            }
        }
    }

    @Test
    fun `missing file reads as null`() = withTemp { temp, owner ->
        val dataDir = temp.resolve("data")
        val missing = dataDir.resolve("missing")

        assertNull(DesktopFileSecurity.readPrivateFile(missing, owner, listOf(dataDir)))
        // Отсутствие файла важнее отсутствия каталога: чтение ничего не создаёт.
        assertFalse(Files.exists(dataDir, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun `createPrivateFile creates owner-only file and refuses existing`() = withTemp { temp, owner ->
        val dir = temp.resolve("keys")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)
        val target = dir.resolve("key")

        DesktopFileSecurity.createPrivateFile(target).use { channel ->
            channel.write(java.nio.ByteBuffer.wrap("key-bytes".toByteArray()))
        }
        assertEquals("key-bytes", Files.readString(target))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS),
            )
        }

        assertFailsWith<FileAlreadyExistsException> {
            DesktopFileSecurity.createPrivateFile(target).close()
        }
        assertEquals("key-bytes", Files.readString(target))
    }

    @Test
    fun `moveAtomically respects replace flag`() = withTemp { temp, owner ->
        val dir = temp.resolve("moves")
        DesktopFileSecurity.ensurePrivateDir(dir, owner)

        val firstPart = dir.resolve(".first.part")
        DesktopFileSecurity.createPrivateFile(firstPart).use {
            it.write(java.nio.ByteBuffer.wrap("first".toByteArray()))
        }
        val target = dir.resolve("target")
        DesktopFileSecurity.moveAtomically(firstPart, target, replace = false)
        assertEquals("first", Files.readString(target))
        assertFalse(Files.exists(firstPart, LinkOption.NOFOLLOW_LINKS))
        if (hasPosix()) {
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS),
            )
        }

        // Без замены существующая цель — FileAlreadyExistsException, содержимое прежнее.
        val secondPart = dir.resolve(".second.part")
        DesktopFileSecurity.createPrivateFile(secondPart).use {
            it.write(java.nio.ByteBuffer.wrap("second".toByteArray()))
        }
        assertFailsWith<FileAlreadyExistsException> {
            DesktopFileSecurity.moveAtomically(secondPart, target, replace = false)
        }
        assertEquals("first", Files.readString(target))
        DesktopFileSecurity.moveAtomically(secondPart, target, replace = true)
        assertEquals("second", Files.readString(target))

        // Симлинк-цель не заменяется.
        val outside = temp.resolve("outside")
        Files.writeString(outside, "outside")
        val link = dir.resolve("link")
        if (runCatching { Files.createSymbolicLink(link, outside) }.isSuccess) {
            val thirdPart = dir.resolve(".third.part")
            DesktopFileSecurity.createPrivateFile(thirdPart).use {
                it.write(java.nio.ByteBuffer.wrap("third".toByteArray()))
            }
            assertFailsWith<Exception> {
                DesktopFileSecurity.moveAtomically(thirdPart, link, replace = true)
            }
            assertEquals("outside", Files.readString(outside))
            assertTrue(Files.isSymbolicLink(link))
        }
    }

    @Test
    fun `file identity rejects changed or unavailable fileKey`() = withTemp { temp, _ ->
        val file = temp.resolve("identity")
        Files.writeString(file, "data")
        val real = Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

        assertTrue(DesktopFileSecurity.sameFileIdentity(real, real))
        assertFalse(DesktopFileSecurity.sameFileIdentity(real, FakeAttributes(real, key = "other-key")))
        assertFalse(DesktopFileSecurity.sameFileIdentity(real, FakeAttributes(real, key = null)))
        assertFalse(DesktopFileSecurity.sameFileIdentity(FakeAttributes(real, key = null), real))
        assertFalse(DesktopFileSecurity.sameFileIdentity(real, FakeAttributes(real, regular = false)))
    }

    @Test
    fun `windows acl restricts file and directory to owner`() {
        if (hasPosix() || !hasAcl()) return
        withTemp { temp, owner ->
            val file = temp.resolve("acl-file")
            Files.writeString(file, "data")
            DesktopFileSecurity.restrictFileToOwner(file)
            val fileOwner = Files.getOwner(file, LinkOption.NOFOLLOW_LINKS)
            val fileEntries = assertNotNull(aclView(file)).acl
            assertTrue(fileEntries.isNotEmpty())
            assertTrue(fileEntries.all { it.type() == AclEntryType.ALLOW && it.principal() == fileOwner })

            // Каталог получает наследуемую запись, и созданный в нём файл — только владельца.
            val dir = temp.resolve("acl-dir")
            DesktopFileSecurity.ensurePrivateDir(dir, owner)
            val dirEntries = assertNotNull(aclView(dir)).acl
            assertTrue(dirEntries.isNotEmpty())
            assertTrue(dirEntries.all { it.type() == AclEntryType.ALLOW && it.principal() == owner })
            assertTrue(
                dirEntries.any { entry ->
                    entry.type() == AclEntryType.ALLOW &&
                        entry.principal() == owner &&
                        AclEntryFlag.FILE_INHERIT in entry.flags() &&
                        AclEntryFlag.DIRECTORY_INHERIT in entry.flags()
                },
            )

            val child = dir.resolve("child")
            Files.writeString(child, "child")
            val childEntries = assertNotNull(aclView(child)).acl
            assertTrue(childEntries.isNotEmpty())
            assertTrue(childEntries.all { it.type() == AclEntryType.ALLOW && it.principal() == owner })
        }
    }

    private fun aclView(path: Path): AclFileAttributeView? =
        Files.getFileAttributeView(path, AclFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)

    private class FakeAttributes(
        private val delegate: BasicFileAttributes,
        private val key: Any? = delegate.fileKey(),
        private val regular: Boolean = delegate.isRegularFile,
    ) : BasicFileAttributes {
        override fun lastModifiedTime(): FileTime = delegate.lastModifiedTime()
        override fun lastAccessTime(): FileTime = delegate.lastAccessTime()
        override fun creationTime(): FileTime = delegate.creationTime()
        override fun isRegularFile(): Boolean = regular
        override fun isDirectory(): Boolean = delegate.isDirectory()
        override fun isSymbolicLink(): Boolean = delegate.isSymbolicLink()
        override fun isOther(): Boolean = delegate.isOther()
        override fun size(): Long = delegate.size()
        override fun fileKey(): Any? = key
    }

    private fun hasPosix(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    private fun hasAcl(): Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("acl")
}
