package ru.agimate.mobile.core.views

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Адрес единственного документа HTML-предпросмотра на схеме вью.
 *
 * Хост ровно `preview`, без поддоменов: origin сверяется равенством, а не префиксом. Схема общая с
 * хостами вью (`agimateview`), но у предпросмотра свой хост и свой одноразовый документ без
 * обёртки и моста.
 */
internal object DesktopHtmlPreviewAddress {
    const val HOST = "preview"
    const val URL = "agimateview://preview/document.html"
}

/**
 * Выдача файла предпросмотра по схеме `agimateview`: ровно один раз и только по своему адресу.
 *
 * Отдаётся только `GET` (без учёта регистра) на точный [DesktopHtmlPreviewAddress.URL]; чужой
 * адрес или метод — `Forbidden`. Файл проверяется здесь же (fail-closed): обычный, не симлинк и
 * не битая ссылка, расширение `.html`/`.htm`/`.xhtml`. Отсутствующий или неподходящий файл
 * одноразовую выдачу не расходует. Тип содержимого задаётся расширением
 * (`application/xhtml+xml` для `.xhtml`, иначе `text/html`) без принудительной кодировки — её
 * определяет сам документ. CSP строгий: сеть и встроенные кадры отключены, инлайн-скрипты и стили
 * самого документа работают.
 *
 * Флаг одноразовый и атомарный: движок может прийти за документом конкурентно. [release] обнуляет
 * источник и закрывает выдачу навсегда.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DesktopHtmlPreviewResponder(file: () -> File?) {

    /*
     * Источник сменный: его лямбда захватывает файл предпросмотра, а обработчик схемы от
     * браузера не отцепить. После release() источник отпускается здесь, и удержание
     * конфигурация → обработчик → responder больше не держит файл живым.
     */
    @Volatile
    private var source: (() -> File?)? = file

    private val served = AtomicBoolean(false)

    /** Отпускает источник; после этого ответы — `Forbidden`. Повторный вызов безопасен. */
    fun release() {
        source = null
    }

    fun respond(url: String, method: String): DesktopDocument {
        if (url != DesktopHtmlPreviewAddress.URL) return DesktopDocument.Forbidden
        if (!method.equals("GET", ignoreCase = true)) return DesktopDocument.Forbidden
        // Сначала файл: отсутствующий или неподходящий не должен расходовать одноразовую выдачу.
        val file = source?.invoke() ?: return DesktopDocument.Forbidden
        if (!isPreviewDocumentFile(file)) return DesktopDocument.Forbidden
        if (!served.compareAndSet(false, true)) return DesktopDocument.Forbidden
        return DesktopDocument.FileBytes(
            file = file,
            csp = ViewCsp.policy(null).header,
            contentType = contentType(file),
        )
    }

    private fun contentType(file: File): String =
        if (file.name.endsWith(".xhtml", ignoreCase = true)) XHTML_MIME else HTML_MIME

    private companion object {
        const val HTML_MIME = "text/html"
        const val XHTML_MIME = "application/xhtml+xml"
    }
}

/**
 * Файл, который можно выдать предпросмотру: обычный, не симлинк и не битая ссылка, с расширением
 * `.html`/`.htm`/`.xhtml`. Общая проверка для ответчика и хоста: хост отсекает неподходящий файл
 * до запуска движка, чтобы не получить пустой `403` без ошибки и повтора.
 */
internal fun isPreviewDocumentFile(file: File?): Boolean {
    if (file == null) return false
    return runCatching {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) return@runCatching false
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching false
        val name = path.fileName?.toString()?.lowercase() ?: return@runCatching false
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return@runCatching false
        name.substring(dot + 1) in HTML_EXTENSIONS
    }.getOrDefault(false)
}

private val HTML_EXTENSIONS: Set<String> = setOf("html", "htm", "xhtml")
