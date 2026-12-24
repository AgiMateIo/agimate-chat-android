@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package ru.agimate.mobile.core.views

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import javax.swing.SwingUtilities
import org.cef.callback.CefCallback
import org.cef.callback.CefResourceReadCallback
import org.cef.callback.CefResourceSkipCallback
import org.cef.handler.CefResourceHandler
import org.cef.misc.BoolRef
import org.cef.misc.IntRef
import org.cef.misc.LongRef
import org.cef.misc.StringRef
import org.cef.network.CefRequest
import org.cef.network.CefResponse

/**
 * Документ, который песочница отдаёт по своей схеме.
 *
 * [Html] — доверенная обёртка или вью в памяти (текст кодируется в UTF-8); [FileBytes] — файл
 * предпросмотра, который читается потоком байтов без копирования в строку; [Forbidden] — `403` без
 * тела (повторный запрос, чужой адрес, недоступный файл).
 */
internal sealed interface DesktopDocument {
    data class Html(val html: String, val csp: String) : DesktopDocument
    data class FileBytes(val file: File, val csp: String, val contentType: String) : DesktopDocument
    data object Forbidden : DesktopDocument
}

/**
 * Заголовки ответа схемы: явный тип содержимого, CSP и запрет кэширования.
 *
 * CSP передаётся только заголовком ответа, а не `<meta>` в документе, поэтому страница не может его
 * снять или обойти разметкой. `no-store` не даёт документу осесть в кэше Chromium.
 */
internal fun desktopSchemeHeaders(
    csp: String,
    contentType: String = "text/html; charset=utf-8",
): Map<String, String> = mapOf(
    "Content-Type" to contentType,
    "Content-Security-Policy" to csp,
    "Cache-Control" to "no-store",
)

/**
 * Чистое ядро ответа схемы: резолв документа, заголовки и поток байтов без типов CEF.
 *
 * Документ резолвится ровно один раз ([prepare]) — повторные вызовы не расходуют одноразовую
 * выдачу. `read`/`skip` работают с байтами: `0` у `read` — конец потока, положительное число —
 * прочитано байт; `skip` возвращает фактически пропущенное число, а [ERR_FAILED] (`-2`) —
 * ошибку, отмену или EOF без пропущенных байт (так CEF понимает ошибку запроса).
 */
internal class DesktopSchemeResponse(
    private val url: String,
    private val method: String,
    private val serve: (url: String, method: String) -> DesktopDocument,
) {
    /** Подготовленные параметры HTTP-ответа. */
    data class Prepared(
        val status: Int,
        val headers: Map<String, String>,
        val mimeType: String,
        val length: Long,
    )

    private val prepareLock = Any()
    private var prepared: Prepared? = null

    @Volatile
    private var stream: InputStream? = null

    @Volatile
    private var cancelled = false

    /** Сколько байт тела ещё не прочитано/не пропущено; `-1` — длина неизвестна. */
    private var remainingBytes = 0L

    /** Резолвит документ один раз и возвращает статус, заголовки, MIME и длину тела. */
    fun prepare(): Prepared = synchronized(prepareLock) {
        prepared?.let { return it }
        // Ошибка источника документов не должна ронять нативный колбэк: отвечаем 403.
        val document = runCatching { serve(url, method) }.getOrElse { DesktopDocument.Forbidden }
        val result = when (document) {
            is DesktopDocument.Html -> {
                val bytes = document.html.encodeToByteArray()
                stream = ByteArrayInputStream(bytes)
                remainingBytes = bytes.size.toLong()
                Prepared(
                    status = 200,
                    headers = desktopSchemeHeaders(document.csp),
                    mimeType = "text/html",
                    length = bytes.size.toLong(),
                )
            }
            is DesktopDocument.FileBytes -> openFile(document)
            DesktopDocument.Forbidden -> forbidden()
        }
        prepared = result
        result
    }

    /** Читает до [bytesToRead] байт: `> 0` — прочитано, `0` — конец, `-2` — ошибка/отмена. */
    fun read(dataOut: ByteArray, bytesToRead: Int): Int {
        if (cancelled) return ERR_FAILED
        val input = stream ?: return 0
        if (bytesToRead <= 0) return 0
        val read = try {
            input.read(dataOut, 0, minOf(bytesToRead, dataOut.size))
        } catch (_: IOException) {
            closeStream()
            return ERR_FAILED
        }
        if (read <= 0) {
            closeStream()
            return 0
        }
        if (remainingBytes > 0) remainingBytes = maxOf(0L, remainingBytes - read)
        return read
    }

    /**
     * Пропускает до [bytesToSkip] байт (Range-запросы): возвращает фактически пропущенное число,
     * `0` — запрошен ноль байт, `-2` — отмена, ошибка или EOF на первом же шаге.
     */
    fun skip(bytesToSkip: Long): Long {
        val input = stream
        if (cancelled || input == null || bytesToSkip < 0) return ERR_FAILED.toLong()
        if (bytesToSkip == 0L) return 0
        // Известную длину ограничиваем остатком: FileInputStream.skip умеет уйти за EOF и
        // вернуть запрошенное число, хотя реально пропустил меньше.
        val target = if (remainingBytes >= 0) minOf(bytesToSkip, remainingBytes) else bytesToSkip
        if (target == 0L) return ERR_FAILED.toLong()
        var remaining = target
        try {
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                } else if (input.read() >= 0) {
                    // `InputStream.skip` вправе вернуть 0 до EOF — пропускаем байт чтением.
                    remaining--
                } else {
                    break
                }
            }
        } catch (_: IOException) {
            closeStream()
            return ERR_FAILED.toLong()
        }
        val skipped = target - remaining
        if (skipped > 0 && remainingBytes > 0) {
            remainingBytes = maxOf(0L, remainingBytes - skipped)
        }
        return if (skipped > 0) skipped else ERR_FAILED.toLong()
    }

    /** Отменяет запрос: дальнейшее чтение и пропуск возвращают ошибку. */
    fun cancel() {
        cancelled = true
        closeStream()
    }

    private fun openFile(document: DesktopDocument.FileBytes): Prepared {
        val input = runCatching { FileInputStream(document.file) }.getOrNull()
            ?: return forbidden()
        stream = input
        val length = runCatching { document.file.length() }.getOrNull() ?: -1L
        remainingBytes = length
        return Prepared(
            status = 200,
            headers = desktopSchemeHeaders(document.csp, document.contentType),
            mimeType = document.contentType.substringBefore(';').trim().ifEmpty { "application/octet-stream" },
            // IntRef JCEF 152 — int; слишком большой файл отдаём с неизвестной длиной.
            length = if (length in 0..Int.MAX_VALUE) length else -1L,
        )
    }

    private fun forbidden(): Prepared {
        remainingBytes = 0
        return Prepared(
            status = 403,
            headers = mapOf(
                "Content-Type" to "text/plain; charset=utf-8",
                "Cache-Control" to "no-store",
            ),
            mimeType = "text/plain",
            length = 0L,
        )
    }

    private fun closeStream() {
        val input = stream ?: return
        stream = null
        runCatching { input.close() }
    }

    companion object {
        /** Код ошибки CEF (`net::ERR_FAILED`) для `bytesRead`/`bytesSkipped`. */
        const val ERR_FAILED = -2
    }
}

/**
 * Адаптер [DesktopSchemeResponse] к `CefResourceHandler` JCEF 152.
 *
 * Обработчик создаётся на один запрос из `getResourceHandler` и держит замыкание [serve] этого
 * браузера: глобальной фабрики схемы нет, поэтому чужие браузеры и потоки до [serve] не доходят.
 * Новый API (`open`/`read`/`skip`) — рабочий путь CEF; старые `processRequest`/`readResponse`
 * реализованы для совместимости. Резолв и чтение делегированы чистому [DesktopSchemeResponse].
 */
internal class DesktopViewSchemeHandler(
    serve: (url: String, method: String) -> DesktopDocument,
    url: String,
    method: String,
) : CefResourceHandler {

    private val body = DesktopSchemeResponse(url, method, serve)

    /** Рабочий путь CEF: ответ доступен сразу, поэтому `handleRequest = true`. */
    override fun open(request: CefRequest, handleRequest: BoolRef, callback: CefCallback): Boolean {
        body.prepare()
        handleRequest.set(true)
        return true
    }

    /** Старый API: сообщаем CEF, что заголовки готовы, синхронным `Continue()`. */
    override fun processRequest(request: CefRequest, callback: CefCallback): Boolean {
        body.prepare()
        callback.Continue()
        return true
    }

    override fun getResponseHeaders(
        response: CefResponse,
        responseLength: IntRef,
        redirectUrl: StringRef,
    ) {
        val prepared = body.prepare()
        response.status = prepared.status
        response.mimeType = prepared.mimeType
        response.setHeaderMap(prepared.headers)
        responseLength.set(prepared.length.toInt())
    }

    override fun read(
        dataOut: ByteArray,
        bytesToRead: Int,
        bytesRead: IntRef,
        callback: CefResourceReadCallback,
    ): Boolean = readBytes(dataOut, bytesToRead, bytesRead)

    /** Старый API чтения: тот же поток байтов, без асинхронного колбэка. */
    override fun readResponse(
        dataOut: ByteArray,
        bytesToRead: Int,
        bytesRead: IntRef,
        callback: CefCallback,
    ): Boolean = readBytes(dataOut, bytesToRead, bytesRead)

    override fun skip(
        bytesToSkip: Long,
        bytesSkipped: LongRef,
        callback: CefResourceSkipCallback,
    ): Boolean {
        val skipped = body.skip(bytesToSkip)
        if (skipped < 0) {
            bytesSkipped.set(DesktopSchemeResponse.ERR_FAILED.toLong())
            return false
        }
        bytesSkipped.set(skipped)
        if (skipped == 0L) {
            // CEF трактует `true` вместе с `bytes_skipped = 0` как «результат придёт колбэком»:
            // завершаем пропуск нуля байт на следующем тике EDT, не в реентерабельном вызове.
            SwingUtilities.invokeLater { runCatching { callback.Continue(0) } }
        }
        return true
    }

    override fun cancel() {
        body.cancel()
    }

    private fun readBytes(dataOut: ByteArray, bytesToRead: Int, bytesRead: IntRef): Boolean {
        val read = body.read(dataOut, bytesToRead)
        bytesRead.set(read)
        return read > 0
    }

    companion object {
        /** Ответ `403` без тела для чужого хоста своей схемы. */
        fun forbidden(): DesktopViewSchemeHandler = DesktopViewSchemeHandler(
            serve = { _, _ -> DesktopDocument.Forbidden },
            url = "",
            method = "GET",
        )
    }
}
