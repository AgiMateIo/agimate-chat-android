package ru.agimate.mobile.core.files

import coil3.PlatformContext
import coil3.SingletonImageLoader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.buffer
import okio.sink
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.share.diskFileName
import ru.agimate.mobile.core.share.uniqueFileName
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_prepare
import ru.agimate.mobile.shared.generated.resources.error_file_save
import ru.agimate.mobile.shared.generated.resources.error_storage_unavailable
import ru.agimate.mobile.shared.generated.resources.file_default_name
import java.io.File
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.UserPrincipal
import java.util.Comparator
import java.util.UUID

/** Закэшированный файл desktop: обычный файл в приватном каталоге кэша приложения. */
class DesktopCachedFile(val file: File) : CachedFile

/**
 * Временная desktop-реализация фазы 4: [FileStore] на `java.io.File` с приватным кэшем.
 *
 * Кэш для передачи наружу лежит в `~/.agimate/cache` (если домашний каталог недоступен — в
 * принадлежащем пользователю каталоге внутри `java.io.tmpdir`), создаётся с правами `0700` и
 * принадлежностью текущему пользователю; символьные ссылки в пути кэша отвергаются. Файлы
 * качаются в уникальный `.part` через `CREATE_NEW` + `NOFOLLOW_LINKS` с правами `0600` и
 * атомарно переносятся на место, готовый файл обязан быть обычным файлом. Сохранённые файлы —
 * в `~/Downloads/AgiMate`.
 *
 * `clear()` стирает кэш и чистит кэш Coil через `SingletonImageLoader`, как Android:
 * `ImageLoader` живёт всё время работы процесса и держит открытый `DiskLruCache`. Полноценные
 * диалоги файлов и системный share появятся в фазе 5, она же заменит каталог на данные ОС.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopFileStore @Inject constructor(
    private val downloader: FileDownloader,
) : FileStore {

    private val homeDir: Path? by lazy {
        System.getProperty("user.home")
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Path.of(it) }.getOrNull() }
    }

    private val expectedOwner: UserPrincipal? by lazy {
        homeDir?.let { home -> runCatching { Files.getOwner(home) }.getOrNull() }
    }

    private val isPosix: Boolean by lazy {
        runCatching { FileSystems.getDefault().supportedFileAttributeViews().contains("posix") }.getOrDefault(false)
    }

    override suspend fun cache(file: RemoteFile): CachedFile = withContext(Dispatchers.IO) {
        val slot = cacheRoot().resolve(cacheKey(file))
        ensurePrivateDir(slot, checkOwner = homeDir != null)

        val name = diskName(file)
        val target = slot.resolve(name)
        if (target.parent != slot) {
            throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target escapes slot")
        }
        rejectSymlink(target)
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target is not a file")
        }

        val ready = Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.size(target) > 0L
        if (!ready) {
            pruneStaleParts(slot)
            // Уникальное имя: CREATE_NEW не спотыкается об огрызок прошлой попытки, а чужой
            // симлинк с таким именем не откроется из-за NOFOLLOW_LINKS.
            val part = slot.resolve(".${UUID.randomUUID()}.part")
            try {
                createPrivateFile(part).sink().buffer().use { sink ->
                    downloader.download(file.url, sink)
                }
                moveAtomically(part, target)
            } finally {
                runCatching { Files.deleteIfExists(part) }
            }
        }

        DesktopCachedFile(target.toFile())
    }

    override suspend fun save(file: RemoteFile): SavedTo = withContext(Dispatchers.IO) {
        val dir = File(System.getProperty("user.home"), DOWNLOADS_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw ApiException.Malformed(uiText(Res.string.error_storage_unavailable), "mkdirs failed")
        }

        val name = diskName(file)
        val target = File(dir, uniqueFileName(name) { File(dir, it).exists() })
        try {
            target.outputStream().sink().buffer().use { sink -> downloader.download(file.url, sink) }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        if (file.isImage) SavedTo.GALLERY else SavedTo.DOWNLOADS
    }

    /**
     * Выход из аккаунта: стираем приватный кэш и кэши Coil, как Android. Сохранённое человеком
     * в `~/Downloads/AgiMate` не трогаем — это его файлы.
     */
    override fun clear() {
        runCatching {
            val root = cacheRootLocation()
            if (root.parent != null && Files.isSymbolicLink(root.parent)) error("symlinked cache parent")
            if (Files.isSymbolicLink(root)) {
                Files.deleteIfExists(root)
            } else if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
                Files.walk(root).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
                }
            }
        }
        val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
        loader.diskCache?.clear()
        loader.memoryCache?.clear()
    }

    // ---------------------------------------------------------------- приватный каталог

    private fun cacheRootLocation(): Path {
        val home = homeDir ?: return fallbackCacheRoot()
        return home.resolve(".agimate").resolve(CACHE_DIR)
    }

    private fun fallbackCacheRoot(): Path {
        val user = System.getProperty("user.name").orEmpty().ifBlank { "user" }
        val suffix = Integer.toHexString(user.hashCode())
        return Path.of(System.getProperty("java.io.tmpdir"), "agimate-cache-$suffix")
    }

    private fun cacheRoot(): Path {
        val root = cacheRootLocation()
        val parent = root.parent
        val fromHome = homeDir != null
        if (fromHome && parent != null) ensurePrivateDir(parent, checkOwner = true)
        ensurePrivateDir(root, checkOwner = fromHome)
        return root
    }

    private fun ensurePrivateDir(dir: Path, checkOwner: Boolean) {
        rejectSymlink(dir)
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (isPosix) {
                    Files.createDirectories(
                        dir,
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
                    )
                } else {
                    Files.createDirectories(dir)
                }
            } catch (_: FileAlreadyExistsException) {
                // Параллельный вызов успел создать каталог — проверим его ниже.
            }
            rejectSymlink(dir)
        }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache path is not a directory")
        }
        restrictDirToOwner(dir)
        if (checkOwner) verifyOwner(dir)
    }

    private fun rejectSymlink(path: Path) {
        if (Files.isSymbolicLink(path)) {
            throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "symlinked cache path")
        }
    }

    private fun verifyOwner(dir: Path) {
        val expected = expectedOwner ?: return
        val actual = runCatching { Files.getOwner(dir, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: return
        if (actual != expected) {
            throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache dir owned by another user")
        }
    }

    private fun createPrivateFile(path: Path): OutputStream {
        val options: Set<OpenOption> = setOf(
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        )
        val channel: SeekableByteChannel = if (isPosix) {
            Files.newByteChannel(
                path,
                options,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
            )
        } else {
            Files.newByteChannel(path, options).also { restrictFileToOwner(path) }
        }
        return Channels.newOutputStream(channel)
    }

    private fun moveAtomically(part: Path, target: Path) {
        rejectSymlink(target)
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            runCatching { Files.deleteIfExists(target) }
            throw ApiException.Malformed(uiText(Res.string.error_file_save), "cache target is not a file")
        }
        restrictFileToOwner(target)
    }

    private fun pruneStaleParts(slot: Path) {
        val deadline = System.currentTimeMillis() - PART_TTL_MILLIS
        runCatching {
            Files.newDirectoryStream(slot, ".*.part").use { entries ->
                for (entry in entries) {
                    val modified = runCatching {
                        Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis()
                    }.getOrDefault(0L)
                    if (modified < deadline) runCatching { Files.deleteIfExists(entry) }
                }
            }
        }
    }

    private fun restrictFileToOwner(path: Path) {
        if (isPosix) {
            runCatching { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------")) }
        } else {
            val file = path.toFile()
            runCatching {
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
                file.setExecutable(false, false)
            }
        }
    }

    private fun restrictDirToOwner(path: Path) {
        if (isPosix) {
            runCatching { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------")) }
        } else {
            val file = path.toFile()
            runCatching {
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setExecutable(false, false)
                file.setExecutable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
            }
        }
    }

    // ---------------------------------------------------------------- имена и хэши

    private fun cacheKey(file: RemoteFile): String {
        val address = file.url.substringBefore('?')
        val version = file.version?.toString() ?: versionParam(file.url) ?: address
        return "${file.id ?: address}@$version".hashCode().toUInt().toString(16)
    }

    private fun versionParam(url: String): String? =
        url.substringAfter('?', "").split('&')
            .firstOrNull { it.startsWith("v=") }
            ?.removePrefix("v=")

    private suspend fun diskName(file: RemoteFile): String = diskFileName(
        name = file.name,
        extension = extensionOf(file.mime),
        fallback = getString(Res.string.file_default_name),
    )

    private fun extensionOf(mime: String?): String? = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        else -> null
    }

    private companion object {
        const val CACHE_DIR = "cache"
        const val PART_TTL_MILLIS = 60L * 60 * 1000

        /** Папка сохранённых файлов: `~/Downloads/AgiMate`, как одноимённая папка на Android. */
        const val DOWNLOADS_DIR = "Downloads/AgiMate"
    }
}
