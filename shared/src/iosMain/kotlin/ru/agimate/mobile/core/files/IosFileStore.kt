@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.files

import coil3.PlatformContext
import coil3.SingletonImageLoader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAuthorizationStatus
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.share.diskFileName
import ru.agimate.mobile.core.share.iosExtensionForMimeType
import ru.agimate.mobile.core.share.uniqueFileName
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_prepare
import ru.agimate.mobile.shared.generated.resources.error_file_save
import ru.agimate.mobile.shared.generated.resources.error_storage_unavailable
import ru.agimate.mobile.shared.generated.resources.file_default_name

/**
 * Каталоги iOS-хранилищ: кэш (`Library/Caches/AgiMate`) и сохранённые документы
 * (`Documents/AgiMate`).
 *
 * Кэш стирается при выходе из аккаунта (`clear()`), а также по усмотрению системы — там лежат
 * скачанные для показа и передачи файлы и снимки камеры (`cache/camera`). Документы — личные
 * файлы человека, сохранённые через «Файлы»; их `clear()` не трогает. Каталоги создаёт
 * [IosFileStore] при записи, а не [default] — чтение пути ничего на диск не кладёт.
 */
class IosPaths(
    val cacheDir: NSURL,
    val documentsDir: NSURL,
) {
    companion object {
        private const val FOLDER = "AgiMate"

        /** Каталоги приложения в песочнице: кэш и документы с подкаталогом `AgiMate`. */
        fun default(): IosPaths {
            val manager = NSFileManager.defaultManager
            val caches = manager.URLForDirectory(
                directory = NSCachesDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = false,
                error = null,
            ) ?: NSURL.fileURLWithPath(NSTemporaryDirectory())
            val documents = manager.URLForDirectory(
                directory = NSDocumentDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = false,
                error = null,
            ) ?: NSURL.fileURLWithPath(NSTemporaryDirectory())
            return IosPaths(
                cacheDir = subdirectory(caches, FOLDER),
                documentsDir = subdirectory(documents, FOLDER),
            )
        }

        private fun subdirectory(base: NSURL, name: String): NSURL =
            base.URLByAppendingPathComponent(name)
                ?: NSURL.fileURLWithPath((base.path ?: "") + "/" + name)
    }
}

/** Закэшированный файл iOS: обычный файл в приватном каталоге кэша приложения. */
class IosCachedFile(val url: NSURL) : CachedFile

/** Сохранение картинки в системную галерею (Photos, только добавление). */
interface IosPhotoSaver {
    suspend fun saveImage(fileUrl: NSURL): Boolean
}

/**
 * Галерея iOS через Photos с доступом add-only (`PHAccessLevelAddOnly`): приложению не нужен
 * доступ ко всей библиотеке, только право добавить свой снимок.
 *
 * Разрешение запрашивается в момент сохранения. Для этого в Info.plist оболочки нужен
 * `NSPhotoLibraryAddUsageDescription` (задача Swift-шелла). Пути файлов не логируются.
 */
class PhotosLibrarySaver : IosPhotoSaver {

    override suspend fun saveImage(fileUrl: NSURL): Boolean {
        val status = requestAddOnlyAuthorization()
        if (status != PHAuthorizationStatusAuthorized && status != PHAuthorizationStatusLimited) {
            return false
        }
        return suspendCancellableCoroutine { continuation ->
            PHPhotoLibrary.sharedPhotoLibrary().performChanges(
                changeBlock = {
                    PHAssetCreationRequest.creationRequestForAssetFromImageAtFileURL(fileUrl)
                },
                completionHandler = { success, _ ->
                    if (continuation.isActive) continuation.resume(success)
                },
            )
        }
    }

    private suspend fun requestAddOnlyAuthorization(): PHAuthorizationStatus =
        suspendCancellableCoroutine { continuation ->
            PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status ->
                if (continuation.isActive) continuation.resume(status)
            }
        }
}

/**
 * iOS-реализация [FileStore]: кэш в `paths.cacheDir`, сохранение картинок в галерею через
 * [IosPhotoSaver], остальных файлов — в «Файлы» (`paths.documentsDir`).
 *
 * Вся файловая работа идёт на `Dispatchers.IO`, как в desktop-хранилище. Скачивание — okio
 * `FileSystem.SYSTEM`: файл сначала пишется в уникальный `.part` рядом и только потом
 * переносится на место, чтобы оборванная закачка не была принята за готовый файл. Кэш
 * переиспользуется по ключу «id@версия»: повторно тот же файл не качается. Ошибки ввода-вывода и
 * файловой системы превращаются в [ApiException.Malformed] с текстами
 * `error_file_prepare`/`error_file_save`/`error_storage_unavailable`; отказы скачивания
 * (истёкшая ссылка, `404`) остаются своими типами [ApiException].
 *
 * `save()` для картинки скачивает временный файл в кэш и отдаёт его `PHPhotoLibrary` add-only;
 * отказ библиотеки — [ApiException.Malformed]. Остальные файлы ложатся в `paths.documentsDir`
 * с уникальными именами (`doc.txt`, `doc (2).txt`, …) и переживают `clear()`.
 *
 * `clear()` стирает `paths.cacheDir` целиком — вместе с `camera/`, куда пишет снимки пикер
 * камеры, — и кэши Coil через `SingletonImageLoader` (тот держит открытый `DiskLruCache`, его
 * нельзя вынимать из-под него удалением каталога). Сохранённые документы не трогаются: это
 * файлы человека.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosFileStore @Inject constructor(
    private val downloader: FileDownloader,
    private val paths: IosPaths,
    private val photoSaver: IosPhotoSaver,
) : FileStore {

    override suspend fun cache(file: RemoteFile): CachedFile = withContext(Dispatchers.IO) {
        val name = diskName(file)
        val root = requirePath(paths.cacheDir, Res.string.error_storage_unavailable)
        storageGuard(Res.string.error_storage_unavailable) {
            FileSystem.SYSTEM.createDirectories(root)
        }
        val target = cacheGuard {
            val slot = root / cacheKey(file)
            FileSystem.SYSTEM.createDirectories(slot)
            val candidate = slot / name
            if (candidate.parent != slot) {
                throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target escapes slot")
            }
            val metadata = FileSystem.SYSTEM.metadataOrNull(candidate)
            if (metadata != null && !metadata.isRegularFile) {
                throw ApiException.Malformed(uiText(Res.string.error_file_prepare), "cache target is not a file")
            }
            val ready = metadata != null && (metadata.size ?: 0L) > 0L
            CacheTarget(slot, candidate, ready)
        }

        if (!target.ready) {
            val part = target.slot / ".${NSUUID().UUIDString}.part"
            try {
                cacheGuard {
                    FileSystem.SYSTEM.sink(part).buffer().use { sink ->
                        downloader.download(file.url, sink)
                    }
                    FileSystem.SYSTEM.delete(target.target, mustExist = false)
                    FileSystem.SYSTEM.atomicMove(part, target.target)
                }
            } finally {
                runCatching { FileSystem.SYSTEM.delete(part, mustExist = false) }
            }
        }

        IosCachedFile(NSURL.fileURLWithPath(target.target.toString()))
    }

    override suspend fun save(file: RemoteFile): SavedTo = withContext(Dispatchers.IO) {
        val name = diskName(file)
        if (file.isImage) {
            saveImageToGallery(file)
        } else {
            saveDocument(file, name)
        }
    }

    private suspend fun saveImageToGallery(file: RemoteFile): SavedTo {
        val root = requirePath(paths.cacheDir, Res.string.error_storage_unavailable)
        storageGuard(Res.string.error_storage_unavailable) {
            FileSystem.SYSTEM.createDirectories(root)
        }
        val temp = root / "tmp-${NSUUID().UUIDString}"
        try {
            saveGuard {
                FileSystem.SYSTEM.sink(temp).buffer().use { sink ->
                    downloader.download(file.url, sink)
                }
            }
            val saved = saveGuard {
                photoSaver.saveImage(NSURL.fileURLWithPath(temp.toString()))
            }
            if (!saved) {
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "photo library denied")
            }
        } finally {
            runCatching { FileSystem.SYSTEM.delete(temp, mustExist = false) }
        }
        return SavedTo.GALLERY
    }

    private suspend fun saveDocument(file: RemoteFile, name: String): SavedTo {
        val dir = requirePath(paths.documentsDir, Res.string.error_storage_unavailable)
        storageGuard(Res.string.error_storage_unavailable) {
            FileSystem.SYSTEM.createDirectories(dir)
        }
        val part = dir / ".${NSUUID().UUIDString}.part"
        try {
            saveGuard {
                FileSystem.SYSTEM.sink(part).buffer().use { sink ->
                    downloader.download(file.url, sink)
                }
                moveToUniqueTarget(part, dir, name)
            }
        } finally {
            runCatching { FileSystem.SYSTEM.delete(part, mustExist = false) }
        }
        return SavedTo.DOCUMENTS
    }

    private fun moveToUniqueTarget(part: Path, dir: Path, name: String): Path {
        repeat(MAX_UNIQUE_ATTEMPTS) {
            val candidateName = uniqueFileName(name) { FileSystem.SYSTEM.exists(dir / it) }
            val candidate = dir / candidateName
            if (candidate.parent != dir) {
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "save target escapes dir")
            }
            if (FileSystem.SYSTEM.exists(candidate)) {
                // uniqueFileName исчерпал суффиксы (2..99), а существующий файл затирать нельзя.
                throw ApiException.Malformed(uiText(Res.string.error_file_save), "cannot allocate unique file name")
            }
            val moved = try {
                FileSystem.SYSTEM.atomicMove(part, candidate)
                true
            } catch (e: okio.IOException) {
                // Гонка с другим сохранением: если имя заняли, пробуем следующее.
                if (!FileSystem.SYSTEM.exists(candidate)) throw e
                false
            }
            if (moved) return candidate
        }
        throw ApiException.Malformed(uiText(Res.string.error_file_save), "cannot allocate unique file name")
    }

    override fun clear() {
        runCatching {
            val cache = paths.cacheDir.path ?: return@runCatching
            FileSystem.SYSTEM.deleteRecursively(cache.toPath(), mustExist = false)
        }
        val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
        loader.diskCache?.clear()
        loader.memoryCache?.clear()
    }

    // ---------------------------------------------------------------- служебное

    private fun requirePath(url: NSURL, text: StringResource): Path {
        val path = url.path
        if (path.isNullOrBlank()) {
            throw ApiException.Malformed(uiText(text), "missing directory path")
        }
        return path.toPath()
    }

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

    private fun extensionOf(mime: String?): String? =
        mime?.let { iosExtensionForMimeType(it) }

    private inline fun <T> storageGuard(text: StringResource, block: () -> T): T = guard(text, block)

    private inline fun <T> cacheGuard(block: () -> T): T = guard(Res.string.error_file_prepare, block)

    private inline fun <T> saveGuard(block: () -> T): T = guard(Res.string.error_file_save, block)

    private inline fun <T> guard(text: StringResource, block: () -> T): T = try {
        block()
    } catch (e: ApiException) {
        throw e
    } catch (e: okio.IOException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage io error")
    } catch (e: IOException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage io error")
    } catch (e: IllegalStateException) {
        throw ApiException.Malformed(uiText(text), e.message ?: "storage state error")
    }

    private data class CacheTarget(val slot: Path, val target: Path, val ready: Boolean)

    private companion object {
        const val MAX_UNIQUE_ATTEMPTS = 16
    }
}
