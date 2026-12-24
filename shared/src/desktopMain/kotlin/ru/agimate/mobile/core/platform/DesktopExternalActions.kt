package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.files.DesktopCachedFile
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission

/**
 * Постоянная desktop-реализация [ExternalActions] на AWT `Desktop` и системном буфере обмена.
 *
 * `copyText` и `shareText` работают с системным буфером: отдельного share-листа на desktop нет
 * (`PlatformCapabilities.Desktop.shareSheet = false`), поэтому «поделиться» текстом — это копия.
 * `openUrl` открывает только https. Сохранённые и закэшированные файлы открываются в системном
 * приложении, но проверка перед `Desktop.open` закрытая (fail-closed): файл обязан быть обычным,
 * не симлинком, без executable-бита; расширение должно быть в белом списке безопасных типов и
 * давать ту же категорию, что и известный mime. Пустое или неизвестное расширение, пустой или
 * неизвестный mime, их расхождение и макросодержащие форматы отвергаются; опасные и исполняемые
 * расширения перечислены отдельно. `shareFile` открывает каталог файла. Загрузки пишутся с
 * правами `0600` и без права запуска.
 *
 * [openHtmlInBrowser] — единственный путь, где активное содержимое явно уходит в системный
 * браузер; автоматических вызовов нет. Как и у [openFile], проверка закрытая (fail-closed):
 * только обычный не-симлинк `.html`/`.htm`/`.xhtml` без executable-бита, лежащий каноническим
 * путём внутри `paths.cacheDir` без симлинков среди предков.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopExternalActions @Inject constructor(
    private val paths: DesktopPaths,
) : ExternalActions {

    override val clipboardConfirmsItself: Boolean = false

    override suspend fun copyText(text: String) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }

    /** «Поделиться» текстом на desktop — это копия в буфер обмена: share-листа нет. */
    override suspend fun shareText(text: String) {
        copyText(text)
    }

    override suspend fun openUrl(url: String): Boolean {
        if (!isSafeHttpsUrl(url)) return false
        return runCatching {
            Desktop.getDesktop().browse(URI(url))
        }.isSuccess
    }

    override suspend fun openFile(file: CachedFile, mime: String?) {
        val cached = file as? DesktopCachedFile ?: return
        if (!isSafeToOpen(cached.file, mime)) return
        runCatching { Desktop.getDesktop().open(cached.file) }
    }

    override suspend fun shareFile(file: CachedFile, mime: String?) {
        val cached = file as? DesktopCachedFile ?: return
        val path = cached.file.toPath()
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return
        val parent = cached.file.parentFile ?: return
        runCatching { Desktop.getDesktop().open(parent) }
    }

    override suspend fun openHtmlInBrowser(file: CachedFile, mime: String?): Boolean {
        val cached = file as? DesktopCachedFile ?: return false
        if (!isHtmlFileAllowedToOpen(cached.file)) return false
        return runCatching { Desktop.getDesktop().browse(cached.file.toURI()) }.isSuccess
    }

    // ---------------------------------------------------------------- проверка файла

    internal fun isSafeToOpen(file: File, mime: String?): Boolean =
        runCatching { isSafeToOpenUnchecked(file, mime) }.getOrDefault(false)

    internal fun isHtmlFileAllowedToOpen(file: File): Boolean =
        runCatching { isHtmlFileAllowedToOpenUnchecked(file) }.getOrDefault(false)

    private fun isHtmlFileAllowedToOpenUnchecked(file: File): Boolean {
        val raw = file.toPath()
        val path = raw.toAbsolutePath().normalize()
        // Путь с `..` или относительный может вести себя иначе при открытии браузером, чем при
        // проверке; принимаем только уже нормализованный абсолютный путь.
        if (raw != path) return false
        if (Files.isSymbolicLink(path)) return false
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false
        if (hasExecutePermission(path)) return false

        val name = path.fileName?.toString()?.lowercase() ?: return false
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return false
        if (name.substring(dot + 1) !in HTML_EXTENSIONS) return false

        val cacheRaw = paths.cacheDir.toAbsolutePath().normalize()
        if (Files.isSymbolicLink(cacheRaw)) return false
        if (!Files.isDirectory(cacheRaw, LinkOption.NOFOLLOW_LINKS)) return false
        // Системные префиксы вроде /var на macOS сами являются симлинками, поэтому корень кэша
        // канонизируется, а каждый предок внутри кэша проверяется ниже по отдельности.
        val canonicalCache = cacheRaw.toRealPath()
        val canonicalFile = path.toRealPath()
        if (canonicalFile == canonicalCache || !canonicalFile.startsWith(canonicalCache)) return false

        var ancestor = path.parent
        while (ancestor != null && ancestor != cacheRaw) {
            if (Files.isSymbolicLink(ancestor)) return false
            ancestor = ancestor.parent
        }
        return ancestor != null
    }

    private fun isSafeToOpenUnchecked(file: File, mime: String?): Boolean {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) return false
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false
        if (hasExecutePermission(path)) return false

        val name = file.name.lowercase()
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return false
        val extension = name.substring(dot + 1)
        if (extension in DANGEROUS_EXTENSIONS) return false

        val extensionKind = extensionFamilies[extension] ?: return false
        val mimeKind = mimeFamily(mime) ?: return false
        return extensionKind == mimeKind
    }

    private fun hasExecutePermission(path: Path): Boolean {
        if (!isPosix) {
            // На Windows POSIX-бита запуска нет, а `File.canExecute()` истинен для любого
            // существующего файла и отрёзал бы все файлы; исполняемость там задаёт расширение,
            // и его проверяют белый список и список опасных расширений.
            return false
        }
        val posix = runCatching { Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS) }
            .getOrNull() ?: return true
        return PosixFilePermission.OWNER_EXECUTE in posix ||
            PosixFilePermission.GROUP_EXECUTE in posix ||
            PosixFilePermission.OTHERS_EXECUTE in posix
    }

    private enum class FileKind { IMAGE, PDF, TEXT, DOCUMENT, AUDIO, VIDEO, ARCHIVE }

    private fun mimeFamily(mime: String?): FileKind? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase()
        if (type.isNullOrEmpty()) return null
        // Активное содержимое и макросодержащие документы не открываем даже при совпадении
        // расширения: mime всё равно может быть подделан, вторая линия защиты — белый список.
        if (type == "text/html" || type == "application/xhtml+xml" || type == "image/svg+xml") return null
        if (type.contains("macroenabled") || type.contains("macro-enabled") || type.contains("vbaproject")) return null
        return when {
            type == "application/pdf" -> FileKind.PDF
            type.startsWith("image/") -> FileKind.IMAGE
            type.startsWith("audio/") -> FileKind.AUDIO
            type.startsWith("video/") -> FileKind.VIDEO
            type == "text/rtf" || type == "application/rtf" ||
                type.contains("msword") || type.contains("ms-excel") || type.contains("ms-powerpoint") ||
                type.contains("officedocument") || type.contains("opendocument") -> FileKind.DOCUMENT
            type.startsWith("text/") || type == "application/json" || type == "application/xml" -> FileKind.TEXT
            type == "application/zip" || type == "application/x-tar" || type == "application/gzip" ||
                type == "application/x-gzip" || type == "application/x-bzip2" ||
                type == "application/x-xz" || type == "application/x-7z-compressed" ||
                type == "application/x-rar-compressed" || type == "application/vnd.rar" -> FileKind.ARCHIVE
            else -> null
        }
    }

    private val isPosix: Boolean by lazy {
        runCatching { FileSystems.getDefault().supportedFileAttributeViews().contains("posix") }.getOrDefault(false)
    }

    private companion object {
        /** Расширения HTML-документов, которые разрешено явно открыть в браузере. */
        val HTML_EXTENSIONS: Set<String> = setOf("html", "htm", "xhtml")

        /** Расширения, которые ОС запускает как код, устанавливает или открывает как сценарий. */
        val DANGEROUS_EXTENSIONS: Set<String> = setOf(
            // macOS / Unix
            "app", "command", "sh", "bash", "zsh", "ksh", "csh", "tcsh", "fish",
            "scpt", "scptd", "applescript", "workflow", "action", "terminal", "tool",
            "appimage", "run", "desktop", "dmg", "pkg", "mpkg", "deb", "rpm", "apk",
            "msix", "appx", "bin", "out", "so", "dylib",
            // Windows
            "exe", "bat", "cmd", "com", "scr", "pif", "lnk", "url", "reg", "msi", "msp", "mst", "msc",
            "vbs", "vbe", "vb", "js", "jse", "mjs", "cjs", "ws", "wsf", "wsc", "wsh", "hta", "cpl",
            "ps1", "ps2", "psm1", "psd1", "ps1xml", "psc1", "pssc", "chm",
            "gadget", "application", "library-ms", "settingcontent-ms", "search-ms", "scf",
            "diagcab", "diagcfg", "diagpkg", "theme", "themepack", "dll",
            // Переносимые сценарии и архивы исполняемого кода
            "jar", "jnlp", "py", "pyw", "pl", "pm", "rb", "php", "lua", "tcl", "kts",
            // Office с макросами
            "docm", "xlsm", "pptm", "dotm", "xltm", "potm", "ppsm", "xlam", "ppam", "xlsb",
        )

        /**
         * Белый список безопасных расширений с категорией файла. Открытие закрытое: неизвестное
         * расширение не пропускаем, а сверяем категорию с mime. HTML/SVG и макросодержащие
         * Office-форматы в список не входят.
         */
        val extensionFamilies: Map<String, FileKind> = mapOf(
            "jpg" to FileKind.IMAGE, "jpeg" to FileKind.IMAGE, "jpe" to FileKind.IMAGE,
            "png" to FileKind.IMAGE, "gif" to FileKind.IMAGE, "webp" to FileKind.IMAGE,
            "bmp" to FileKind.IMAGE, "tif" to FileKind.IMAGE, "tiff" to FileKind.IMAGE,
            "heic" to FileKind.IMAGE, "heif" to FileKind.IMAGE, "avif" to FileKind.IMAGE,
            "ico" to FileKind.IMAGE, "jfif" to FileKind.IMAGE,
            "pdf" to FileKind.PDF,
            "txt" to FileKind.TEXT, "text" to FileKind.TEXT, "log" to FileKind.TEXT,
            "md" to FileKind.TEXT, "markdown" to FileKind.TEXT, "csv" to FileKind.TEXT,
            "tsv" to FileKind.TEXT, "json" to FileKind.TEXT, "xml" to FileKind.TEXT,
            "yaml" to FileKind.TEXT, "yml" to FileKind.TEXT, "toml" to FileKind.TEXT,
            "ini" to FileKind.TEXT,
            "doc" to FileKind.DOCUMENT, "docx" to FileKind.DOCUMENT,
            "xls" to FileKind.DOCUMENT, "xlsx" to FileKind.DOCUMENT,
            "ppt" to FileKind.DOCUMENT, "pptx" to FileKind.DOCUMENT,
            "rtf" to FileKind.DOCUMENT, "odt" to FileKind.DOCUMENT,
            "ods" to FileKind.DOCUMENT, "odp" to FileKind.DOCUMENT,
            "mp3" to FileKind.AUDIO, "wav" to FileKind.AUDIO, "ogg" to FileKind.AUDIO,
            "oga" to FileKind.AUDIO, "flac" to FileKind.AUDIO, "m4a" to FileKind.AUDIO,
            "aac" to FileKind.AUDIO, "opus" to FileKind.AUDIO, "wma" to FileKind.AUDIO,
            "aiff" to FileKind.AUDIO, "aif" to FileKind.AUDIO, "mid" to FileKind.AUDIO,
            "midi" to FileKind.AUDIO,
            "mp4" to FileKind.VIDEO, "m4v" to FileKind.VIDEO, "mov" to FileKind.VIDEO,
            "webm" to FileKind.VIDEO, "mkv" to FileKind.VIDEO, "avi" to FileKind.VIDEO,
            "wmv" to FileKind.VIDEO, "flv" to FileKind.VIDEO, "mpeg" to FileKind.VIDEO,
            "mpg" to FileKind.VIDEO, "3gp" to FileKind.VIDEO,
            "zip" to FileKind.ARCHIVE, "tar" to FileKind.ARCHIVE, "gz" to FileKind.ARCHIVE,
            "tgz" to FileKind.ARCHIVE, "bz2" to FileKind.ARCHIVE, "xz" to FileKind.ARCHIVE,
            "7z" to FileKind.ARCHIVE, "rar" to FileKind.ARCHIVE,
        )
    }
}
