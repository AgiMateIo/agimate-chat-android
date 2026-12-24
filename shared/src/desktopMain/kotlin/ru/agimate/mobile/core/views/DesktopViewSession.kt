package ru.agimate.mobile.core.views

import androidx.compose.ui.graphics.Color
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject
import org.cef.CefApp
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.callback.CefQueryCallback
import org.cef.handler.CefMessageRouterHandlerAdapter
import ru.agimate.mobile.core.platform.Logger

/**
 * Сеанс desktop-вью: обёртка, мост и общий протокол поверх [DesktopSandboxBrowser].
 *
 * Токен рождается на экземпляр; обёртка и вью отдаются схемой через общий
 * [ViewHostDocumentResponder] по одному разу, а сообщения моста принимаются только из главного
 * фрейма с точным origin обёртки ([allowedDesktopViewMessage]) и разбираются общим кодеком.
 * Исходящие сообщения уходят обёртке через `window.__agimateHostReceive`; все они — ответы на
 * сообщения моста, поэтому документ к этому моменту уже загружен.
 *
 * Браузер создаётся в конструкторе (вызывать на EDT, как и [start]/[release]): так его зовёт
 * Compose. Создание может бросить нативный ресурс даже после успешного [DesktopCefRuntime.app],
 * поэтому вызывающий хост оборачивает его в обработку ошибки и сообщает `onRendererGone`.
 * [release] идемпотентен и снимает всё в безопасном порядке: выдачу документов и сессию, затем
 * браузер (он снимает роутер с клиента) и только после этого — сам роутер.
 *
 * Все обращения к [ViewHostSession] идут с UI-потока: на macOS CEF UI-поток совпадает с AppKit/EDT,
 * а на Windows/Linux он отдельный, поэтому принятые запросы `CefMessageRouter.onQuery`
 * переносятся на EDT через [DesktopQueryDispatcher]; `onQuery` при этом возвращает `true` сразу и
 * не блокирует CEF-поток.
 */
internal class DesktopViewSession(
    app: CefApp,
    hostHtml: String,
    content: String,
    hostContext: ViewHostContext,
    background: Color,
    onCallTool: suspend (String, JsonObject) -> JsonObject,
    onOpenLink: suspend (String) -> String?,
    private val onRendererGone: () -> Unit,
    scope: CoroutineScope,
    toolErrorText: suspend (Throwable) -> String,
    policy: ViewPolicy = ViewCsp.policy(null),
    toolCall: ViewCallData? = null,
    onResize: (Double) -> Unit = {},
    private val logger: Logger,
) {
    private val token = UUID.randomUUID().toString()
    private val wrapperHtml = buildViewWrapper(
        hostHtml = hostHtml,
        viewUrl = ViewHostAddress.VIEW_URL,
        token = token,
        background = background.toCssHex(),
    )
    private val responder = ViewHostDocumentResponder(
        wrapper = { wrapperHtml },
        view = { content },
        policy = { policy },
    )

    private val lock = Any()
    private var started = false
    private var released = false
    private var rendererGoneReported = false

    /** Браузер песочницы; создан в конструкторе и живёт до [release]. */
    val browser: DesktopSandboxBrowser = DesktopSandboxBrowser(
        app = app,
        config = DesktopSandboxBrowser.Config(
            scheme = ViewHostAddress.SCHEME,
            host = ViewHostAddress.HOST,
            policy = policy,
            navigation = ViewNavigationRule(),
            serve = { url, method ->
                when (val response = responder.respond(url, method)) {
                    is ViewHostDocumentResponse.Html -> DesktopDocument.Html(response.html, response.csp)
                    is ViewHostDocumentResponse.Forbidden -> DesktopDocument.Forbidden
                }
            },
            onExternalLink = { url -> onOpenLink(url) },
            onRendererGone = ::reportRendererGone,
            background = background,
        ),
        logger = logger,
    )

    /** Протокол, вызовы тулов и доставка данных вызова — общая логика всех платформ. */
    private val session = ViewHostSession(
        hostContext = hostContext,
        scope = scope,
        send = { message ->
            browser.executeJavaScript(
                "window.__agimateHostReceive(${jsStringLiteral(encodeViewBridgeRpc(message))})",
            )
        },
        onCallTool = onCallTool,
        onOpenLink = onOpenLink,
        toolErrorText = toolErrorText,
        onResize = { onResize(it) },
        toolCall = toolCall,
    )
    private val bridge = DesktopViewBridge(
        token = token,
        onHello = {},
        onRpc = session::onMessage,
    )
    private val queryDispatcher = DesktopQueryDispatcher(
        isReleased = { synchronized(lock) { released } },
        handle = bridge::handle,
    )
    private val router: CefMessageRouter = CefMessageRouter.create(
        CefMessageRouter.CefMessageRouterConfig(JS_QUERY_FUNCTION, JS_CANCEL_FUNCTION),
        MessageRouterHandler(),
    )

    /**
     * Подключает мост и запрашивает загрузку обёртки. Роутер ставится до загрузки, иначе `hello`
     * из неё некому принять; вызов выполняется один раз после конструктора. Фактическая загрузка
     * в `DesktopSandboxBrowser` ждёт `onAfterCreated` и первого показа поверхности.
     */
    fun start() {
        synchronized(lock) {
            if (released) return
            check(!started) { "DesktopViewSession запускается один раз" }
            started = true
        }
        browser.addMessageRouter(router)
        browser.start(ViewHostAddress.URL)
    }

    /** Данные вызова изменились; доставку ведёт [ViewHostSession.updateToolCall]. */
    fun updateToolCall(data: ViewCallData?) {
        session.updateToolCall(data)
    }

    /**
     * Снимает мост, выдачу документов и закрывает браузер; повторный вызов безопасен.
     * Вызывается с UI-потока (EDT).
     */
    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
        }
        responder.release()
        session.release()
        try {
            browser.close()
        } catch (throwable: Throwable) {
            logger.warn(TAG, "Не удалось закрыть браузер вью", throwable)
        } finally {
            // Владелец роутера — сеанс: браузер лишь снимает его с клиента в close().
            runCatching { router.dispose() }
                .onFailure { logger.warn(TAG, "Не удалось освободить мост вью", it) }
        }
    }

    /**
     * Один общий guard на renderer-gone (ошибка песочницы или падение процесса): вызывающий
     * получает событие ровно один раз, даже если браузер и сеанс сообщают оба.
     */
    private fun reportRendererGone() {
        val notify = synchronized(lock) {
            if (released || rendererGoneReported) {
                false
            } else {
                rendererGoneReported = true
                true
            }
        }
        if (notify) onRendererGone()
    }

    private inner class MessageRouterHandler : CefMessageRouterHandlerAdapter() {
        override fun onQuery(
            browser: CefBrowser?,
            frame: CefFrame?,
            queryId: Long,
            request: String?,
            persistent: Boolean,
            callback: CefQueryCallback,
        ): Boolean {
            if (synchronized(lock) { released }) {
                callback.failure(-1, FORBIDDEN)
                return true
            }
            val body = allowedDesktopViewMessage(
                isMainFrame = frame?.isMain == true,
                frameUrl = frame?.url,
                body = request,
            )
            if (body == null) {
                callback.failure(-1, FORBIDDEN)
                return true
            }
            // Принятый запрос трогает ViewHostSession (callData, sendJob, linkJobs), поэтому идёт
            // на EDT вместе с release/updateToolCall; проверка release — атомарно внутри задачи.
            queryDispatcher.dispatch(
                body = body,
                onAccepted = { callback.success("") },
                onForbidden = { callback.failure(-1, FORBIDDEN) },
            )
            return true
        }
    }

    private companion object {
        const val TAG = "DesktopCef"
        const val JS_QUERY_FUNCTION = "__agimateHostPost"
        const val JS_CANCEL_FUNCTION = "__agimateHostCancel"
        const val FORBIDDEN = "forbidden"
    }
}

/**
 * Переносит принятый запрос моста на EDT.
 *
 * [isReleased] проверяется внутри задачи на EDT, до [handle]: `release` вызывается с того же
 * потока, поэтому после закрытия сеанса запоздавший запрос получает `forbidden`, а не трогает
 * уже снятое состояние. [schedule] вынесен параметром для тестов; по умолчанию — [runOnEdt].
 */
internal class DesktopQueryDispatcher(
    private val isReleased: () -> Boolean,
    private val handle: (String) -> Unit,
    private val schedule: (() -> Unit) -> Unit = ::runOnEdt,
) {
    fun dispatch(
        body: String,
        onAccepted: () -> Unit,
        onForbidden: () -> Unit,
    ) {
        schedule {
            if (isReleased()) {
                onForbidden()
            } else {
                handle(body)
                onAccepted()
            }
        }
    }
}
