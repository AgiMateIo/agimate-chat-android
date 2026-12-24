package ru.agimate.mobile.core.files

import coil3.PlatformContext
import coil3.SingletonImageLoader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Sink
import okio.buffer
import okio.sink
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.DesktopFileSecurity
import ru.agimate.mobile.core.platform.DesktopPaths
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
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.UserPrincipal
import java.util.Comparator
import java.util.UUID

/** Закэшированный файл desktop: обычный файл в приватном каталоге кэша приложения. */
class DesktopCachedFile(val file: File) : CachedFile

/**
 * Desktop-реализация [FileStore] с каталогами ОС ([DesktopPaths]) и fail-closed проверками
 * [DesktopFileSecurity].
 *
 * Кэш для передачи наружу лежит в `paths.cacheDir` (каталог данных ОС, который стирается при
 * выходе из аккаунта), сохраняется в подкаталоги с ключом файла. Каталоги создаются с правами
 * `0700`, проверяются на владельца и отсутствие симлинков; ошибки смены прав не проглатываются.
 * Файлы качаются в уникальный `.part` через `CREATE_NEW` + `NOFOLLOW_LINKS` с правами `0600`
 * и атомарно переносятся на место, готовый файл обязан быть обычным файлом. Сохранённые файлы
 * ложатся в `paths.downloadsDir` (`~/Downloads/AgiMate`) с теми же проверками и уникальными
 * именами, не перезаписывая существующие. Галереи на desktop нет, поэтому туда ложатся все файлы
 * (включая картинки) и `save()` всегда возвращает [SavedTo.DOWNLOADS].
 *
 * Любые ошибки ввода-вывода и безопасности на путях кэша и сохранения превращаются в
 * [ApiException.Malformed] с текстами `error_file_prepare`/`error_file_save`/
 * `error_storage_unavailable`; отказы скачивания (истёкшая ссылка, отсутствующий файл)
 * остаются своими типами [ApiException].
 *
 * `clear()` стирает только `paths.cacheDir` и кэши Coil через `SingletonImageLoader`, как Android:
 * `ImageLoader` живёт всё время работы процесса и держит открытый `DiskLruCache`. Сохранённое
 * человеком в `paths.downloadsDir` не трогается — это его файлы.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopFileStore @Inject constructor(
    private val downloader: FileDownloader,
    private val paths: DesktopPaths,
) : FileStore {

    /**
     * Владелец, которому должен принадлежать кэш: владелец домашнего каталога. `null` означает,
     * что владельца определить не удалось, и это закрывает доступ к хранилищу (fail-closed).
     */
    private val expectedOwner: UserPrincipal? by lazy { DesktopFileSecurity.homeOwner() }

    override suspend fun cache(file: RemoteFile): CachedFile = withContext(Dispatchers.IO) {
        val name = diskName(file, normalizeHtmlExtension = true)
        storageGuard(Res.string.error_storage_unavailable) {
            DesktopFileSecurity.ensurePrivateDir(paths.cacheDir, expectedOwner)
        }
        val location = cacheGuard {
            val slot = paths.cacheDir.resolve(cacheKey(file))
            DesktopFileSecurity.ensurePrivateDir(slot, expectedOwner, parentIsManaged = true)

            val target = slot.resolve(name)
            if (target.parent != slot) {
                throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target escapes slot")
            }
            if (Files.isSymbolicLink(target)) {
                throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "symlinked cache target")
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
            ) {
                throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target is not a file")
            }
            val ready = Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.size(target) > 0L
            CacheLocation(slot, target, ready)
        }

        if (!location.ready) {
            pruneStaleParts(location.slot)
            // Уникальное имя: CREATE_NEW не спотыкается об огрызок прошлой попытки, а чужой
            // симлинк с таким именем не откроется из-за NOFOLLOW_LINKS.
            val part = location.slot.resolve(".${UUID.randomUUID()}.part")
            try {
                cacheGuard {
                    DesktopFileSecurity.createPrivateFile(part).use { open ->
                        open.sink().buffer().use { sink ->
                            downloader.download(file.url, sink)
                        }
                    }
                    DesktopFileSecurity.moveAtomically(part, location.target, replace = true)
                }
            } finally {
                runCatching { Files.deleteIfExists(part) }
            }
        }

        DesktopCachedFile(location.target.toFile())
    }

    override suspend fun save(file: RemoteFile): SavedTo = withContext(Dispatchers.IO) {
        val name = diskName(file)
        storageGuard(Res.string.error_storage_unavailable) {
            DesktopFileSecurity.ensurePrivateDir(paths.downloadsDir, expectedOwner)
        }
        val dir = paths.downloadsDir
        val part = dir.resolve(".${UUID.randomUUID()}.part")
        try {
            saveGuard {
                DesktopFileSecurity.createPrivateFile(part).use { open ->
                    open.sink().buffer().use { sink ->
                        downloader.download(file.url, sink)
                    }
                }
                moveToUniqueTarget(part, dir, name)
            }
        } finally {
            runCatching { Files.deleteIfExists(part) }
        }
        SavedTo.DOWNLOADS
    }

    private fun moveToUniqueTarget(part: Path, dir: Path, name: String): Path {
        repeat(MAX_UNIQUE_ATTEMPTS) {
            val candidate = dir.resolve(
                uniqueFileName(name) { Files.exists(dir.resolve(it), LinkOption.NOFOLLOW_LINKS) },
            )
            if (candidate.parent != dir) {
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "save target escapes dir")
            }
            if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                // uniqueFileName исчерпал суффиксы (2..99), а существующий файл затирать нельзя.
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "cannot allocate unique file name")
            }
            if (Files.isSymbolicLink(candidate)) {
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "symlinked save target")
            }
            val moved = try {
                DesktopFileSecurity.moveAtomically(part, candidate, replace = false)
                true
            } catch (_: FileAlreadyExistsException) {
                false
            }
            if (moved) return candidate
        }
        throw ApiException.Malformed(uiText(Res.string.error_file_save), "cannot allocate unique file name")
    }

    /**
     * Выход из аккаунта: стираем приватный кэш и кэши Coil, как Android. Сохранённое человеком
     * в `paths.downloadsDir` не трогаем — это его файлы.
     */
    override fun clear() {
        runCatching {
            val root = paths.cacheDir
            if (Files.isSymbolicLink(root)) {
                Files.deleteIfExists(root)
            } else if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
                Files.walk(root).use { entries ->
                    entries.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
                }
            }
        }
        val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
        loader.diskCache?.clear()
        loader.memoryCache?.clear()
    }

    /** Потоковый `Sink` поверх канала, созданного с правами только владельца. */
    private fun SeekableByteChannel.sink(): Sink = Channels.newOutputStream(this).sink()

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

    private inline fun <T> storageGuard(text: StringResource, block: () -> T): T =
        guard(text, block)

    private inline fun <T> cacheGuard(block: () -> T): T =
        guard(Res.string.error_file_prepare, block)

    private inline fun <T> saveGuard(block: () -> T): T =
        guard(Res.string.error_file_save, block)

    private inline fun <T> guard(text: StringResource, block: () -> T): T = try {
        block()
    } catch (e: ApiException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage io error")
    } catch (e: SecurityException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage security error")
    } catch (e: IllegalStateException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage state error")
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

    /**
     * HTML-MIME в кэше обязан получить HTML-расширение: распознаём HTML по MIME, а ответчик
     * предпросмотра и guard «Открыть в браузере» смотрят на расширение. Имя из сервера может
     * быть без расширения или с чужим (`index.php`), поэтому заменяем его на `.html`/`.xhtml`.
     */
    private suspend fun diskName(file: RemoteFile, normalizeHtmlExtension: Boolean = false): String {
        val htmlExtension = if (normalizeHtmlExtension) htmlExtensionOf(file.mime) else null
        val name = diskFileName(
            name = file.name,
            extension = htmlExtension ?: extensionOf(file.mime),
            fallback = getString(Res.string.file_default_name),
        )
        if (htmlExtension == null) return name
        val stem = name.substringBeforeLast('.', name)
        return "$stem.$htmlExtension"
    }

    private fun htmlExtensionOf(mime: String?): String? =
        when (mime?.substringBefore(';')?.trim()?.lowercase()) {
            "text/html" -> "html"
            "application/xhtml+xml" -> "xhtml"
            else -> null
        }

    private fun extensionOf(mime: String?): String? = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        else -> null
    }

    private data class CacheLocation(val slot: Path, val target: Path, val ready: Boolean)

    private companion object {
        const val PART_TTL_MILLIS = 60L * 60 * 1000
        const val MAX_UNIQUE_ATTEMPTS = 16
    }
}
