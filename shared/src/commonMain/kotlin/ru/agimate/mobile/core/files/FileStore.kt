package ru.agimate.mobile.core.files

import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.FileCache
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo

/**
 * Скачивание вложения: во временный файл, чтобы отдать другому приложению, или в общую память,
 * чтобы файл остался у человека.
 *
 * Сохранённый файл кладётся в общую память, а не в песочницу приложения: смысл «сохранить» ровно в
 * том, чтобы файл пережил удаление приложения и нашёлся галереей и файловым менеджером.
 *
 * Временная Android-реализация — `AndroidFileStore`.
 */
interface FileStore : FileCache {
    /**
     * Копия файла в кэше — непрозрачный [CachedFile] для чужого приложения.
     *
     * Отдать наружу исходную ссылку нельзя: она подписана, живёт пятнадцать минут и ведёт в наш
     * контур — чужому приложению нужен файл, а не право сходить за ним от нашего имени.
     */
    suspend fun cache(file: RemoteFile): CachedFile

    /**
     * Сохранение в общую память: на Android картинки — в галерею, остальное — в «Загрузки»;
     * на desktop галереи нет, и все файлы, включая картинки, ложатся в «Загрузки».
     */
    suspend fun save(file: RemoteFile): SavedTo
}
