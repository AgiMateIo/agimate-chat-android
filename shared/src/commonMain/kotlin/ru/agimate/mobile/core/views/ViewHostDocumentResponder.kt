package ru.agimate.mobile.core.views

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Результат ответа хоста вью: доверенный HTML с заголовком CSP или запрет.
 */
internal sealed interface ViewHostDocumentResponse {
    data class Html(val html: String, val csp: String) : ViewHostDocumentResponse
    data class Forbidden(val reason: String) : ViewHostDocumentResponse
}

/**
 * Чистая логика выдачи документов хоста: без движка и с побочными эффектами только в счётчиках.
 *
 * Обёртка и вью отдаются ровно один раз за жизнь экземпляра (второй запрос — `Forbidden`), а
 * любой другой адрес или метод — `Forbidden`. Отсутствующий документ одноразовую выдачу не
 * сжигает: пока контроллер не выставил HTML, ответ `Forbidden`, а следующий запрос с готовым
 * документом ещё может быть обслужен. Флаги атомарные, потому что движок может прийти за
 * документом конкурентно.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ViewHostDocumentResponder(
    wrapper: () -> String?,
    view: () -> String?,
    policy: () -> ViewPolicy,
    private val wrapperUrl: String = ViewHostAddress.URL,
    private val viewUrl: String = ViewHostAddress.VIEW_URL,
    private val wrapperCsp: String = viewWrapperCsp(ViewHostAddress.ORIGIN),
) {
    /*
     * Источники документов — сменные и очищаемые: их лямбды захватывают контроллер, а обработчик
     * схемы от конфигурации WebView/браузера не отцепить. Поэтому после release() контроллер
     * отпускается здесь, и удержание конфигурация → обработчик → responder больше не держит его
     * живым.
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

    fun respond(url: String, method: String): ViewHostDocumentResponse {
        val isGet = method.equals("GET", ignoreCase = true)
        return when (url) {
            wrapperUrl ->
                if (isGet) oneShot(wrapperServed, { wrapper?.invoke() }, wrapperCsp)
                else ViewHostDocumentResponse.Forbidden("not served")
            viewUrl -> if (isGet) {
                val csp = policy?.invoke()?.header ?: ViewCsp.policy(null).header
                oneShot(viewServed, { view?.invoke() }, csp)
            } else {
                ViewHostDocumentResponse.Forbidden("not served")
            }
            else -> ViewHostDocumentResponse.Forbidden("not served")
        }
    }

    private fun oneShot(
        served: AtomicBoolean,
        html: () -> String?,
        csp: String,
    ): ViewHostDocumentResponse {
        // Сначала тело: отсутствующий документ не должен расходовать одноразовую выдачу.
        val body = html() ?: return ViewHostDocumentResponse.Forbidden("missing document")
        if (!served.compareAndSet(false, true)) {
            return ViewHostDocumentResponse.Forbidden("already served")
        }
        return ViewHostDocumentResponse.Html(body, csp)
    }
}
