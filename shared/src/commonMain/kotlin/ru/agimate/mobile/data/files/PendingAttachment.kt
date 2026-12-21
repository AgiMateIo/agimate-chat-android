package ru.agimate.mobile.data.files

import ru.agimate.mobile.core.platform.UploadSource
import ru.agimate.mobile.core.ui.text.UiText

/** Выбранный файл, ещё не отправленный. */
data class PendingAttachment(
    val localId: String,
    /** Пусто у файла с сервера, которому имени никто не дал: подпись подставит экран. */
    val name: String,
    val mime: String?,
    val sizeBytes: Long,
    /**
     * Источник на устройстве. Пуст у файла, который уже лежит на сервере: у такого сразу есть
     * [fileId], загружать нечего, и локальной копии не существует.
     */
    val source: UploadSource? = null,
    val fileId: String? = null,
    val uploading: Boolean = true,
    val error: UiText? = null,
) {
    val isImage: Boolean get() = mime?.startsWith("image/") == true
}
