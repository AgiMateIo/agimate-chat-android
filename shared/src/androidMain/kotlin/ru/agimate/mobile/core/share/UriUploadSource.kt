package ru.agimate.mobile.core.share

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import ru.agimate.mobile.core.platform.UploadSource

/**
 * Файл, выбранный системным выбором или снятый камерой, по его `content://`-адресу.
 *
 * Имя и размер берутся из метаданных провайдера при первом обращении; если провайдер их не
 * отдал, имя остаётся пустым (запасное подставит [ru.agimate.mobile.data.files.AttachmentUploader]),
 * а размер — нулевым. Права на адрес живут столько же, сколько у вызывающего, поэтому байты
 * читаются по требованию, а не при выборе: недогруженный файл может так и не понадобиться.
 */
class UriUploadSource(
    private val context: Context,
    private val uri: Uri,
) : UploadSource {

    private val metadata: Pair<String, Long> by lazy { queryMetadata() }

    override val name: String get() = metadata.first

    override val mime: String? get() = context.contentResolver.getType(uri)

    override val sizeBytes: Long get() = metadata.second

    override suspend fun readBytes(): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("unreadable uri")
    }

    private fun queryMetadata(): Pair<String, Long> {
        var name = ""
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: ""
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        return name to size
    }
}
