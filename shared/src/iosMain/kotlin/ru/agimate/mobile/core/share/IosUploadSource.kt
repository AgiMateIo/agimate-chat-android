@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.share

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.longLongValue
import platform.Foundation.pathExtension
import platform.UniformTypeIdentifiers.UTType
import platform.posix.memcpy
import ru.agimate.mobile.core.platform.UploadSource

/**
 * Файл, выбранный системным выбором документов или снятый камерой на iOS.
 *
 * Имя, тип и размер считаются при создании (в пикерах — уже на IO-диспетчере, до возврата на
 * main), чтобы карточка вложения не ходила на диск с UI-потока. Байты читаются по требованию на
 * IO-диспетчере: заранее читать файл до 50 МБ ни к чему.
 *
 * URL из `UIDocumentPickerViewController` (`asCopy = true`) всё равно может быть security-scoped;
 * с [accessSecurityScoped] чтение оборачивается в `startAccessingSecurityScopedResource` /
 * `stopAccessingSecurityScopedResource`, иначе система может отказать в доступе.
 */
class IosUploadSource(
    private val url: NSURL,
    private val accessSecurityScoped: Boolean = false,
) : UploadSource {

    override val name: String = url.lastPathComponent ?: ""

    override val mime: String? = mimeOf(url)

    override val sizeBytes: Long = sizeOf(url)

    override suspend fun readBytes(): ByteArray = withContext(Dispatchers.IO) {
        val scoped = accessSecurityScoped && url.startAccessingSecurityScopedResource()
        try {
            val data = NSData.dataWithContentsOfURL(url) ?: throw IOException("cannot read file")
            data.toByteArray()
        } finally {
            if (scoped) url.stopAccessingSecurityScopedResource()
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        if (size == 0) return ByteArray(0)
        val source = bytes ?: return ByteArray(size)
        return ByteArray(size).also { result ->
            result.usePinned { pinned ->
                memcpy(pinned.addressOf(0), source, length)
            }
        }
    }

    private companion object {
        fun mimeOf(url: NSURL): String? = iosMimeTypeForExtension(url.pathExtension.orEmpty())

        fun sizeOf(url: NSURL): Long {
            val path = url.path ?: return 0L
            val attributes = NSFileManager.defaultManager
                .attributesOfItemAtPath(path, error = null)
                ?: return 0L
            if (attributes[NSFileType] as? String != NSFileTypeRegular) return 0L
            return (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
        }
    }
}

/**
 * Превращает выбранные в пикере адреса в [UploadSource], оставляя только существующие обычные
 * файлы. Каталоги и пропавшие адреса пропускаются, ошибки проверки не роняют выбор.
 */
internal fun iosSourcesFromUrls(urls: List<NSURL>): List<UploadSource> = urls.mapNotNull { url ->
    runCatching {
        val path = url.path ?: return@runCatching null
        val manager = NSFileManager.defaultManager
        if (!manager.fileExistsAtPath(path)) return@runCatching null
        val attributes = manager.attributesOfItemAtPath(path, error = null) ?: return@runCatching null
        val type = attributes[NSFileType] as? String
        if (type == NSFileTypeRegular) IosUploadSource(url, accessSecurityScoped = true) else null
    }.getOrNull()
}

/**
 * MIME-тип по расширению: сначала системный `UTType`, затем запасная таблица частых форматов.
 *
 * В тестовом процессе (без app bundle) база типов `UniformTypeIdentifiers` на симуляторе может не
 * отдать `preferredMIMEType`; тогда тип всё равно нужен карточке вложения.
 */
internal fun iosMimeTypeForExtension(extension: String): String? {
    val normalized = extension.trim().lowercase()
    if (normalized.isEmpty()) return null
    val fromType = runCatching {
        UTType.typeWithFilenameExtension(normalized)?.preferredMIMEType
    }.getOrNull()
    return fromType?.takeIf { it.isNotBlank() } ?: MIME_BY_EXTENSION[normalized]
}

/** Расширение по MIME-типу — обратная сторона [iosMimeTypeForExtension]. */
internal fun iosExtensionForMimeType(mime: String): String? {
    val normalized = mime.substringBefore(';').trim().lowercase()
    if (normalized.isEmpty()) return null
    val fromType = runCatching {
        UTType.typeWithMIMEType(normalized)?.preferredFilenameExtension
    }.getOrNull()
    return fromType?.takeIf { it.isNotBlank() } ?: EXTENSION_BY_MIME[normalized]
}

private val MIME_BY_EXTENSION: Map<String, String> = mapOf(
    "txt" to "text/plain", "text" to "text/plain", "log" to "text/plain",
    "md" to "text/markdown", "markdown" to "text/markdown",
    "csv" to "text/csv", "tsv" to "text/tab-separated-values",
    "html" to "text/html", "htm" to "text/html", "css" to "text/css",
    "js" to "text/javascript", "json" to "application/json", "xml" to "application/xml",
    "yaml" to "application/yaml", "yml" to "application/yaml",
    "pdf" to "application/pdf",
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png",
    "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
    "tif" to "image/tiff", "tiff" to "image/tiff", "heic" to "image/heic", "heif" to "image/heif",
    "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4",
    "ogg" to "audio/ogg", "flac" to "audio/flac", "aac" to "audio/aac",
    "mp4" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm",
    "mkv" to "video/x-matroska", "avi" to "video/x-msvideo", "3gp" to "video/3gpp",
    "zip" to "application/zip", "gz" to "application/gzip", "tar" to "application/x-tar",
    "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar",
    "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "rtf" to "application/rtf", "odt" to "application/vnd.oasis.opendocument.text",
    "ods" to "application/vnd.oasis.opendocument.spreadsheet",
    "odp" to "application/vnd.oasis.opendocument.presentation",
    "epub" to "application/epub+zip", "apk" to "application/vnd.android.package-archive",
)

private val EXTENSION_BY_MIME: Map<String, String> = mapOf(
    "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/png" to "png",
    "image/gif" to "gif", "image/webp" to "webp", "image/bmp" to "bmp",
    "image/tiff" to "tiff", "image/heic" to "heic", "image/heif" to "heif",
    "application/pdf" to "pdf", "text/plain" to "txt", "text/markdown" to "md",
    "text/csv" to "csv", "text/html" to "html", "application/json" to "json",
    "application/xml" to "xml", "application/zip" to "zip", "application/gzip" to "gz",
    "audio/mpeg" to "mp3", "audio/wav" to "wav", "audio/mp4" to "m4a",
    "audio/ogg" to "ogg", "audio/flac" to "flac",
    "video/mp4" to "mp4", "video/quicktime" to "mov", "video/webm" to "webm",
    "application/msword" to "doc",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
    "application/vnd.ms-excel" to "xls",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
    "application/vnd.ms-powerpoint" to "ppt",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
)
