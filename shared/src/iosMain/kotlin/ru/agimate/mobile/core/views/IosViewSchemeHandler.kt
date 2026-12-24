@file:OptIn(
    ExperimentalForeignApi::class,
    BetaInteropApi::class,
)

package ru.agimate.mobile.core.views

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
 * Обработчик схемы `agimateview` для `WKWebView`.
 *
 * Заголовки отдаются как HTTP-ответ: через них до `WKWebView` доезжает `Content-Security-Policy`,
 * а `Cache-Control: no-store` не даёт кэшировать документ. Ответы синхронные, поэтому
 * `stopURLSchemeTask` ничего не отменяет — отменять уже нечего.
 */
internal class IosViewSchemeHandler(
    private val responder: ViewHostDocumentResponder,
) : NSObject(), WKURLSchemeHandlerProtocol {

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, startURLSchemeTask: WKURLSchemeTaskProtocol) {
        val request = startURLSchemeTask.request
        val url = request.URL?.absoluteString.orEmpty()
        val method = request.HTTPMethod ?: "GET"
        val responseUrl = request.URL ?: NSURL(string = IosViewWrapper.URL)
        when (val response = responder.respond(url, method)) {
            is ViewHostDocumentResponse.Html -> {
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
            is ViewHostDocumentResponse.Forbidden -> {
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
