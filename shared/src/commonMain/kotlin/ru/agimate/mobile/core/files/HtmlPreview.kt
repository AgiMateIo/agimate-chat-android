package ru.agimate.mobile.core.files

import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.ui.text.UiText

private const val HTML_MIME = "text/html"
private const val XHTML_MIME = "application/xhtml+xml"
private const val OCTET_STREAM_MIME = "application/octet-stream"

/**
 * HTML-файл ли это: решают вместе MIME и имя, потому что источники знают их по-разному.
 *
 * Явный HTML-MIME (`text/html`, `application/xhtml+xml`) — да, регистр и параметры не важны.
 * Явно другой MIME (например, `image/png`) — нет, даже если файл назван `.html`: тип содержимого
 * важнее имени. Общий или отсутствующий MIME о содержимом ничего не говорит, поэтому решает
 * расширение `.html`/`.htm` без учёта регистра.
 */
fun isHtmlFile(name: String?, mime: String?): Boolean {
    val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (type == HTML_MIME || type == XHTML_MIME) return true
    if (type.isNotEmpty() && type != OCTET_STREAM_MIME) return false
    val fileName = name?.trim()?.lowercase() ?: return false
    return fileName.endsWith(".html") || fileName.endsWith(".htm")
}

/**
 * Состояние полноэкранного HTML-предпросмотра.
 *
 * [fileName] может быть пустым: у файла, созданного агентом, имени иногда нет, и интерфейс
 * показывает строку `files_unnamed`. Скачивание в кэш и повтор на протухшую подпись остаются в
 * экранах-владельцах (`FilesViewModel`, `ChatFileActionsController`); оверлей только рисует
 * переданное состояние.
 */
sealed interface HtmlPreviewState {
    /** Имя файла для шапки; пустая строка — «Без имени». */
    val fileName: String

    /** Файл скачивается в кэш или ждёт свежей подписи. */
    data class Loading(override val fileName: String) : HtmlPreviewState

    /** Файл уже в кэше и показывается в песочнице; [mime] нужен кнопке «Открыть в браузере». */
    data class Ready(
        override val fileName: String,
        val file: CachedFile,
        val mime: String?,
    ) : HtmlPreviewState

    /** Скачать не удалось; [message] — объяснение, `onRetry` запускает повтор загрузки. */
    data class Failed(
        override val fileName: String,
        val message: UiText,
    ) : HtmlPreviewState
}
