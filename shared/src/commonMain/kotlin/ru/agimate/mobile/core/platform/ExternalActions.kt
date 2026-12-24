package ru.agimate.mobile.core.platform

/**
 * Действия, которые приложение отдаёт системе: буфер обмена, «поделиться», открытие ссылки и
 * файлов. Общий код зовёт их отсюда, а не держит `Intent` во ViewModel.
 *
 * [clipboardConfirmsItself] — система сама показывает подтверждение копирования (Android 13+), и
 * своё подтверждение поверх него было бы вторым подряд — и о том же самом.
 *
 * Временная Android-реализация — `AndroidExternalActions` (`ClipboardManager`, `Intent`).
 */
interface ExternalActions {
    val clipboardConfirmsItself: Boolean
    suspend fun copyText(text: String)
    suspend fun shareText(text: String)
    suspend fun openUrl(url: String): Boolean

    /**
     * Открыть файл, уже лежащий в кэше, чужим приложением.
     *
     * Файл уже в кэше, а право на чтение и диалог выбора — обязанность платформы: файл из кэша
     * приложению не принадлежит, и без явного права оно получит по адресу отказ. Неудача запуска
     * не должна ронять экран.
     */
    suspend fun openFile(file: CachedFile, mime: String?)

    /** Поделиться файлом, уже лежащим в кэше; обязанности платформы те же, что у [openFile]. */
    suspend fun shareFile(file: CachedFile, mime: String?)

    /**
     * Явно открыть HTML-файл из кэша в системном браузере; по умолчанию — отказ (`false`).
     *
     * Активное содержимое не уходит в браузер автоматически: это только явное действие
     * пользователя. Допустимость файла решает платформа; desktop пропускает лишь обычный
     * `.html`/`.htm`/`.xhtml` внутри кэша приложения без симлинков и права на запуск.
     * Возвращает `true`, только если браузер действительно удалось запустить.
     */
    suspend fun openHtmlInBrowser(file: CachedFile, mime: String?): Boolean = false
}
