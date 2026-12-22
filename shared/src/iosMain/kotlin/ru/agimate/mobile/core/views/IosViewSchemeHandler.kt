@file:OptIn(
    ExperimentalForeignApi::class,
    ExperimentalAtomicApi::class,
    BetaInteropApi::class,
)

package ru.agimate.mobile.core.views

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.HTTPMethod
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.WebKit.WKURLSchemeHandlerProtocol
import platform.WebKit.WKURLSchemeTaskProtocol
import platform.WebKit.WKWebView
import platform.darwin.NSObject

/**
 * Результат ответа схемы `agimateview`: доверенный HTML с заголовком CSP или запрет.
 */
internal sealed interface IosSchemeResponse {
    data class Html(val html: String, val csp: String) : IosSchemeResponse
    data class Forbidden(val reason: String) : IosSchemeResponse
}

/**
 * Чистая логика выдачи документов хоста: без WebKit и с побочными эффектами только в счётчиках.
 *
 * Обёртка и вью отдаются ровно один раз за жизнь экземпляра (второй запрос — `Forbidden`), а
 * любой другой адрес или метод — `Forbidden`. Отсутствующий документ одноразовую выдачу не
 * сжигает: пока контроллер не выставил HTML, ответ `Forbidden`, а следующий запрос с готовым
 * документом ещё может быть обслужен. Флаги атомарные, потому что WebKit может прийти за
 * документом конкурентно.
 */
internal class IosViewSchemeResponder(
    wrapper: () -> String?,
    view: () -> String?,
    policy: () -> ViewPolicy,
) {
    /*
     * Источники документов — сменные и очищаемые: их лямбды захватывают контроллер, а
     * `WKURLSchemeHandler` от `WKWebViewConfiguration` не отцепить (повторная регистрация схемы
     * бросает исключение, снятия нет). Поэтому после release() контроллер отпускается здесь, и
     * удержание `configuration` → handler → responder больше не держит его живым.
     */
    @Volatile
    private var wrapper: (() -> String?)? = wrapper

    @Volatile
    private var view: (() -> String?)? = view

    @Volatile
    private var policy: (() -> ViewPolicy)? = policy

    private val wrapperServed = AtomicBoolean(false)
    private val viewServed = AtomicBoolean(false)

    /** Отпускает источники документов; после этого ответы — `Forbidden`. Повторный вызов безопасен. */
    fun release() {
        wrapper = null
        view = null
        policy = null
    }

    fun respond(url: String, method: String): IosSchemeResponse {
        val isGet = method.equals("GET", ignoreCase = true)
        return when (url) {
            IosViewWrapper.URL ->
                if (isGet) oneShot(wrapperServed, { wrapper?.invoke() }, IosViewWrapper.WRAPPER_CSP)
                else IosSchemeResponse.Forbidden("not served")
            IosViewWrapper.VIEW_URL -> if (isGet) {
                val csp = policy?.invoke()?.header ?: ViewCsp.policy(null).header
                oneShot(viewServed, { view?.invoke() }, csp)
            } else {
                IosSchemeResponse.Forbidden("not served")
            }
            else -> IosSchemeResponse.Forbidden("not served")
        }
    }

    private fun oneShot(
        served: AtomicBoolean,
        html: () -> String?,
        csp: String,
    ): IosSchemeResponse {
        // Сначала тело: отсутствующий документ не должен расходовать одноразовую выдачу.
        val body = html() ?: return IosSchemeResponse.Forbidden("missing document")
        if (!served.compareAndSet(false, true)) {
            return IosSchemeResponse.Forbidden("already served")
        }
        return IosSchemeResponse.Html(body, csp)
    }
}

/**
 * Обработчик схемы `agimateview` для `WKWebView`.
 *
 * Заголовки отдаются как HTTP-ответ: через них до `WKWebView` доезжает `Content-Security-Policy`,
 * а `Cache-Control: no-store` не даёт кэшировать документ. Ответы синхронные, поэтому
 * `stopURLSchemeTask` ничего не отменяет — отменять уже нечего.
 */
internal class IosViewSchemeHandler(
    private val responder: IosViewSchemeResponder,
) : NSObject(), WKURLSchemeHandlerProtocol {

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, startURLSchemeTask: WKURLSchemeTaskProtocol) {
        val request = startURLSchemeTask.request
        val url = request.URL?.absoluteString.orEmpty()
        val method = request.HTTPMethod ?: "GET"
        val responseUrl = request.URL ?: NSURL(string = IosViewWrapper.URL)
        when (val response = responder.respond(url, method)) {
            is IosSchemeResponse.Html -> {
                val headers: Map<Any?, Any?> = mapOf(
                    "Content-Type" to "text/html; charset=utf-8",
                    "Content-Security-Policy" to response.csp,
                    "Cache-Control" to "no-store",
                )
                startURLSchemeTask.didReceiveResponse(
                    NSHTTPURLResponse(
                        uRL = responseUrl,
                        statusCode = 200,
                        HTTPVersion = "HTTP/1.1",
                        headerFields = headers,
                    ),
                )
                startURLSchemeTask.didReceiveData(response.html.encodeToByteArray().toNSData())
                startURLSchemeTask.didFinish()
            }
            is IosSchemeResponse.Forbidden -> {
                val headers: Map<Any?, Any?> = mapOf(
                    "Content-Type" to "text/plain; charset=utf-8",
                    "Cache-Control" to "no-store",
                )
                startURLSchemeTask.didReceiveResponse(
                    NSHTTPURLResponse(
                        uRL = responseUrl,
                        statusCode = 403,
                        HTTPVersion = "HTTP/1.1",
                        headerFields = headers,
                    ),
                )
                startURLSchemeTask.didReceiveData(NSData())
                startURLSchemeTask.didFinish()
            }
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, stopURLSchemeTask: WKURLSchemeTaskProtocol) {
        // Ответы отдаются синхронно в startURLSchemeTask, отменять нечего.
    }
}

private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }
}
