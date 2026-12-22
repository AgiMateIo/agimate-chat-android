package ru.agimate.mobile.core.share

import java.net.URLConnection
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import ru.agimate.mobile.core.platform.UploadSource

/**
 * Файл, выбранный в системном диалоге `JFileChooser` на desktop.
 *
 * Имя, тип и размер считаются сразу для карточки вложения; байты читаются по требованию на
 * IO-диспетчере. Читается только обычный файл: симлинк, каталог и отсутствующий путь при чтении
 * отвергаются.
 */
class DesktopUploadSource(private val file: Path) : UploadSource {

    override val name: String = runCatching { file.fileName?.toString() }.getOrNull().orEmpty()

    override val mime: String? =
        runCatching { Files.probeContentType(file) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: URLConnection.guessContentTypeFromName(name)

    /** Размер не бросает: гонка с удалением или отказ доступа дают ноль. */
    override val sizeBytes: Long =
        runCatching {
            val attributes = Files.readAttributes(
                file,
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            if (attributes.isRegularFile) attributes.size() else 0L
        }.getOrDefault(0L)

    override suspend fun readBytes(): ByteArray = withContext(Dispatchers.IO) {
        val regular = try {
            !Files.isSymbolicLink(file) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
        } catch (e: java.io.IOException) {
            throw IOException(e.message ?: "cannot read file", e)
        } catch (e: SecurityException) {
            throw IOException(e.message ?: "cannot read file", e)
        }
        if (!regular) throw IOException("not a regular file")

        try {
            // Не `Files.readAllBytes`: канал открывается с NOFOLLOW_LINKS и не пойдёт по ссылке,
            // подменённой между проверкой и открытием. Закрываем сам канал, даже если обёртка
            // потока не успела создаться.
            val channel = Files.newByteChannel(
                file,
                setOf(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS),
            )
            channel.use { open ->
                Channels.newInputStream(open).use { it.readBytes() }
            }
        } catch (e: java.io.IOException) {
            throw IOException(e.message ?: "cannot read file", e)
        } catch (e: SecurityException) {
            throw IOException(e.message ?: "cannot read file", e)
        }
    }
}
