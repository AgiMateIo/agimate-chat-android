@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.views

import androidx.compose.ui.graphics.Color
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.getString
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSUUID
import platform.UIKit.UIColor
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKMediaCaptureType
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKOpenPanelParameters
import platform.WebKit.WKPermissionDecision
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKSecurityOrigin
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.WebKit.WKWindowFeatures
import platform.WebKit.javaScriptEnabled
import platform.darwin.NSObject
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.platform.runOnMain
import ru.agimate.mobile.core.ui.text.resolveText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.views_tool_call_failed

/**
 * Связывает `WKWebView`, мост и протокол в один iOS-хост вью.
 *
 * Устройство повторяет Android-хост: токен рождается на экземпляр, обёртка и вью отдаются
 * схемой `agimateview` по одному разу, навигация наружу отменяется, а сообщения из вью идут только
 * через обёртку главного фрейма. `start` и `release` вызываются с UI-потока — так их зовёт
 * Compose, и `WKWebView` требует того же.
 *
 * `WKWebsiteDataStore.nonPersistentDataStore()` — аналог Android `domStorageEnabled = false` /
 * `databaseEnabled = false`: данные сайта живут в памяти и не переживают экземпляр. Полного
 * запрета `localStorage` в WebKit API нет, поэтому non-persistent store — максимум доступного.
 */
internal class IosViewHostController(
    private val template: String,
    private val content: String,
    private val policy: ViewPolicy,
    private val hostContext: ViewHostContext,
    private val background: Color,
    private val onCallTool: suspend (String, JsonObject) -> JsonObject,
    /** `null` — ссылка открыта; иначе — текст ошибки для страницы. */
    private val onOpenLink: suspend (String) -> String?,
    private val onRendererGone: () -> Unit,
    private val scope: CoroutineScope,
    /** Данные вызова для inline; `null` — лаунчер и полный экран. */
    toolCall: ViewCallData? = null,
    /** Куда страница просит высоту; лаунчер и полный экран это игнорируют. */
    private val onResize: (Double) -> Unit = {},
) {

    /**
     * Документы и мост публикуются между главным потоком и обработчиками WebKit: на новой
     * модели памяти K/N `@Volatile` даёт им формальную видимость между потоками.
     */
    @Volatile
    private var wrapperHtml: String? = null

    @Volatile
    private var viewHtml: String? = null

    @Volatile
    private var bridge: IosViewBridge? = null

    private var started = false

    @Volatile
    private var released = false

    /**
     * Состояние отправки данных вызова — на экземпляр `WKWebView`, а не на карточку.
     *
     * Пересоздание WebView обязано отправить `tool-input` заново; флаг в общем состоянии
     * карточки пропустил бы отправку, и страница осталась бы пустой.
     */
    private var callData = toolCall
    private var initialized = false
    private var inputSent = false
    private var lastResult: JsonObject? = null
    private var initialSendDone = false
    private var sendJob: Job? = null

    /** Открытия ссылок по протоколу: ответы странице идут в порядке вызовов. */
    private val linkJobs = mutableListOf<Job>()

    /** Открытия ссылок по навигации из страницы; отменяются вместе с хостом в [release]. */
    private val linkScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]),
    )

    private val schemeResponder = ViewHostDocumentResponder(
        wrapper = { wrapperHtml },
        view = { viewHtml },
        policy = { policy },
    )
    private val schemeHandler = IosViewSchemeHandler(schemeResponder)
    private val messageHandler = IosViewMessageHandler(::onScriptMessage)
    private val navigationDelegate = IosNavigationDelegate(::decideNavigation, onRendererGone)
    private val uiDelegate = IosUiDelegate()

    /** `WKWebView` создаётся на главном потоке в конструкторе (его зовёт Compose). */
    val webView: WKWebView = buildWebView()

    /**
     * Готовит `WKWebView` и загружает обёртку. Повторный вызов — ошибка: второй `start`
     * зарегистрировал бы второй цикл загрузки поверх уже выданной одноразовой обёртки.
     */
    fun start() {
        // release() мог опередить LaunchedEffect: после release мост и выдачи сняты,
        // запуск загрузил бы обёртку в мёртвый WebView.
        if (released) return
        check(!started) { "IosViewHostController запускается один раз" }
        started = true
        val token = NSUUID().UUIDString
        wrapperHtml = IosViewWrapper.build(
            template = template,
            token = token,
            background = background.toCssHex(),
        )
        viewHtml = content
        // Мост ставится до загрузки: hello из обёртки иначе некому принять.
        bridge = IosViewBridge(
            token = token,
            onHello = {},
            onRpc = ::dispatchMessage,
        )
        val request = NSURLRequest(
            uRL = NSURL(string = IosViewWrapper.URL),
            cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
            timeoutInterval = 0.0,
        )
        runOnMain { webView.loadRequest(request) }
    }

    /**
     * Снимает мост и закрывает выдачу документов: после этого схема отвечает `403`.
     * Вызывается с UI-потока; повторный вызов безопасен.
     */
    fun release() {
        if (released) return
        released = true
        sendJob?.cancel()
        sendJob = null
        linkJobs.forEach { it.cancel() }
        linkJobs.clear()
        linkScope.cancel()
        bridge = null
        wrapperHtml = null
        viewHtml = null
        // Снять обработчик схемы с WKWebViewConfiguration нельзя: повторный setURLSchemeHandler
        // с тем же именем (даже nil) бросает NSInvalidArgumentException и роняет процесс. Поэтому
        // цикл контроллер → схема → responder → контроллер рвём очисткой лямбд responder'а.
        schemeResponder.release()
        messageHandler.release()
        navigationDelegate.release()
        runOnMain {
            webView.configuration.userContentController
                .removeScriptMessageHandlerForName(IosViewWrapper.BRIDGE_NAME)
            webView.stopLoading()
            webView.navigationDelegate = null
            webView.UIDelegate = null
        }
    }

    /**
     * Данные вызова изменились — например, пришёл `result` у detached-вызова.
     *
     * До первого отправления таймер сам возьмёт свежие данные; после — досылается только
     * изменившийся `tool-result`, без повторного `tool-input`.
     */
    fun updateToolCall(data: ViewCallData?) {
        callData = data
        if (data == null || !initialized) return
        if (initialSendDone) {
            sendCallData()
        } else if (sendJob?.isActive != true) {
            scheduleInitialSend()
        }
    }

    private fun buildWebView(): WKWebView {
        val configuration = WKWebViewConfiguration().apply {
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
            setURLSchemeHandler(schemeHandler, forURLScheme = IosViewWrapper.SCHEME)
            preferences.javaScriptEnabled = true
            preferences.javaScriptCanOpenWindowsAutomatically = false
            userContentController.addScriptMessageHandler(
                messageHandler,
                IosViewWrapper.BRIDGE_NAME,
            )
            userContentController.addUserScript(
                WKUserScript(
                    source = BRIDGE_BOOTSTRAP,
                    injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                    forMainFrameOnly = true,
                ),
            )
        }
        val view = WKWebView(
            frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
            configuration = configuration,
        )
        view.allowsLinkPreview = false
        view.allowsBackForwardNavigationGestures = false
        view.opaque = false
        val color = background.toUIColor()
        view.backgroundColor = color
        view.scrollView.backgroundColor = color
        view.navigationDelegate = navigationDelegate
        view.UIDelegate = uiDelegate
        return view
    }

    private fun onScriptMessage(message: WKScriptMessage) {
        if (released) return
        val frame = message.frameInfo
        val origin = frame.securityOrigin
        val body = allowedIosViewMessage(
            name = message.name,
            isMainFrame = frame.mainFrame,
            originProtocol = origin.protocol,
            originHost = origin.host,
            body = message.body,
        ) ?: return
        bridge?.handle(body)
    }

    private fun dispatchMessage(message: JsonObject) {
        // Мост отдаёт уже разобранный объект, а редуктор протокола принимает строку — граница
        // держится там, чтобы разбор вёлся в одном месте и на одном парсере.
        dispatch(ViewProtocol.decode(message.toString(), hostContext))
    }

    private fun dispatch(action: ViewAction) {
        when (action) {
            is ViewAction.Reply -> send(action.reply)
            is ViewAction.Call -> callTool(action)
            is ViewAction.OpenLink -> openLink(action)
            ViewAction.Ready -> onInitialized()
            is ViewAction.Resize -> onResize(action.height)
            ViewAction.Ignore -> Unit
        }
    }

    /**
     * Страница инициализировалась — можно отдавать данные вызова.
     *
     * Задержка не формальность: SDK вью регистрирует обработчики `ontoolinput`/`ontoolresult`
     * в эффекте **после** `initialized` (так делает Excalidraw). Отправка в том же тике теряет
     * данные до того, как обработчики появились.
     */
    private fun onInitialized() {
        initialized = true
        if (callData != null) scheduleInitialSend()
    }

    private fun scheduleInitialSend() {
        sendJob?.cancel()
        sendJob = scope.launch {
            delay(INLINE_DATA_DELAY_MS)
            sendCallData()
        }
    }

    /** `tool-input` — один раз; `tool-result` — после него и только при изменении. */
    private fun sendCallData() {
        val data = callData ?: return
        if (!initialized) return
        if (!inputSent) {
            send(ViewProtocol.toolInputNotification(data.input))
            inputSent = true
        }
        val result = data.result
        if (result != null && result != lastResult) {
            send(ViewProtocol.toolResultNotification(result))
            lastResult = result
        }
        initialSendDone = true
    }

    /** Ответ уходит странице в том же порядке, в каком пришёл вызов: свой id у каждого запроса. */
    private fun callTool(action: ViewAction.Call) {
        scope.launch {
            val reply = try {
                ViewProtocol.resultReply(action.id, onCallTool(action.name, action.arguments))
            } catch (cancelled: CancellationException) {
                // Отмена — не ошибка тула: ответ на отменённый вызов никому не нужен.
                throw cancelled
            } catch (error: Throwable) {
                ViewProtocol.errorReply(
                    action.id,
                    ViewProtocol.INTERNAL_ERROR,
                    toolErrorText(error),
                )
            }
            send(reply)
        }
    }

    private suspend fun toolErrorText(error: Throwable): String =
        (error as? ApiException)?.text?.resolveText()
            ?: getString(Res.string.views_tool_call_failed)

    /**
     * Ссылка из сообщения страницы. Открытие может приостановиться, поэтому ответ уходит из
     * корутины; следующий вызов ждёт предыдущий, чтобы ответы странице шли в порядке запросов.
     */
    private fun openLink(action: ViewAction.OpenLink) {
        linkJobs.removeAll { it.isCompleted }
        val previous = linkJobs.lastOrNull()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            val failure = onOpenLink(action.url.value)
            val reply = if (failure == null) {
                ViewProtocol.resultReply(action.id, JsonObject(emptyMap()))
            } else {
                ViewProtocol.errorReply(action.id, ViewProtocol.INTERNAL_ERROR, failure)
            }
            send(reply)
        }
        linkJobs += job
        job.start()
    }

    private fun send(message: JsonObject) {
        if (released) return
        val script = "window.__agimateHostReceive(${jsStringLiteral(encodeViewBridgeRpc(message))})"
        runOnMain {
            if (!released) {
                webView.evaluateJavaScript(script) { _, _ -> }
            }
        }
    }

    /**
     * Решение по навигации: свои документы (`agimateview://views/...`) разрешены и главному
     * фрейму, и подфрейму (вью живёт в `iframe`), всё остальное отменяется. Внешняя `https`-ссылка
     * главного фрейма уходит в общий обработчик ссылок; внешние подфреймы и не-`https` гасятся
     * молча, чтобы страница не могла уйти в сеть в обход CSP.
     */
    private fun decideNavigation(action: WKNavigationAction): WKNavigationActionPolicy {
        val url = action.request.URL
        val target = action.targetFrame
        val decision = decideIosNavigation(
            scheme = url?.scheme?.lowercase(),
            host = url?.host,
            url = url?.absoluteString,
            isMainFrame = target?.mainFrame ?: true,
        )
        return when (decision) {
            IosNavigationDecision.Allow -> WKNavigationActionPolicy.WKNavigationActionPolicyAllow
            is IosNavigationDecision.OpenExternal -> {
                linkScope.launch { onOpenLink(decision.url) }
                WKNavigationActionPolicy.WKNavigationActionPolicyCancel
            }
            IosNavigationDecision.Cancel -> WKNavigationActionPolicy.WKNavigationActionPolicyCancel
        }
    }

    private companion object {
        /**
         * Пауза после `initialized`: SDK вью вешает обработчики данных в эффекте после него.
         * В вебе ровно эти же 100 мс.
         */
        const val INLINE_DATA_DELAY_MS = 100L

        /**
         * Единственный мост, который видит обёртка: `postMessage` уходит в message handler
         * `AgimateHost`, а ответы натив доставляет через общий `__agimateHostReceive`.
         */
        const val BRIDGE_BOOTSTRAP =
            "window.AgimateHost = { postMessage: function(text) { " +
                "window.webkit.messageHandlers.AgimateHost.postMessage(text); } };"
    }
}

/**
 * Решение по навигации без WebKit, чтобы его можно было проверить тестом.
 *
 * Свои документы (`agimateview://views/...`) разрешены в любом фрейме — страница вью живёт в
 * `iframe` на `page.html`. Внешняя `https`-ссылка главного фрейма уходит в общий обработчик
 * ссылок; внешние подфреймы и всё остальное гасится молча, чтобы страница не могла уйти в сеть
 * в обход CSP. Отсутствие `targetFrame` — новая навигация, то есть главный фрейм.
 */
internal sealed interface IosNavigationDecision {
    data object Allow : IosNavigationDecision
    data object Cancel : IosNavigationDecision
    data class OpenExternal(val url: String) : IosNavigationDecision
}

internal fun decideIosNavigation(
    scheme: String?,
    host: String?,
    url: String?,
    isMainFrame: Boolean,
): IosNavigationDecision {
    if (scheme == IosViewWrapper.SCHEME && host == IosViewWrapper.HOST) {
        return IosNavigationDecision.Allow
    }
    if (isMainFrame && scheme == "https" && url != null) {
        return IosNavigationDecision.OpenExternal(url)
    }
    return IosNavigationDecision.Cancel
}

private fun Color.toUIColor(): UIColor = UIColor(
    red = red.toDouble(),
    green = green.toDouble(),
    blue = blue.toDouble(),
    alpha = alpha.toDouble(),
)

/**
 * `WKScriptMessageHandler` — отдельный `NSObject`: Kotlin/Native не смешивает его с классом.
 * Колбэк сменный: `WKUserContentController` держит обработчик, поэтому после release() ссылка на
 * контроллер из него убирается явно, даже если WebKit ещё не отпустил обработчик.
 */
private class IosViewMessageHandler(
    onMessage: (WKScriptMessage) -> Unit,
) : NSObject(), WKScriptMessageHandlerProtocol {

    @Volatile
    private var onMessage: ((WKScriptMessage) -> Unit)? = onMessage

    fun release() {
        onMessage = null
    }

    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) {
        onMessage?.invoke(didReceiveScriptMessage)
    }
}

/**
 * Делегат навигации с очищаемыми колбэками: после release() он больше не держит контроллер,
 * даже если `WKWebView` ещё не отпустил делегата (у `navigationDelegate` ссылка слабая, но
 * контроллер и делегат не должны образовывать цикл).
 */
private class IosNavigationDelegate(
    onAction: (WKNavigationAction) -> WKNavigationActionPolicy,
    onRendererGone: () -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {

    @Volatile
    private var onAction: ((WKNavigationAction) -> WKNavigationActionPolicy)? = onAction

    @Volatile
    private var onRendererGone: (() -> Unit)? = onRendererGone

    fun release() {
        onAction = null
        onRendererGone = null
    }

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val decision = onAction?.invoke(decidePolicyForNavigationAction)
            ?: WKNavigationActionPolicy.WKNavigationActionPolicyCancel
        decisionHandler(decision)
    }

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
        onRendererGone?.invoke()
    }
}

/**
 * Глушит всё, что `WKWebView` умеет спросить у пользователя: JS-диалоги, новые окна, выбор
 * файлов, захват камеры/микрофона и ориентации. Диалог из чужого документа — готовый способ
 * выманить согласие, поэтому ни один запрос не доходит до экрана.
 */
private class IosUiDelegate : NSObject(), WKUIDelegateProtocol {

    override fun webView(
        webView: WKWebView,
        createWebViewWithConfiguration: WKWebViewConfiguration,
        forNavigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures,
    ): WKWebView? = null

    override fun webView(
        webView: WKWebView,
        runJavaScriptAlertPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: () -> Unit,
    ) {
        completionHandler()
    }

    override fun webView(
        webView: WKWebView,
        runJavaScriptConfirmPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (Boolean) -> Unit,
    ) {
        completionHandler(false)
    }

    override fun webView(
        webView: WKWebView,
        runJavaScriptTextInputPanelWithPrompt: String,
        defaultText: String?,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (String?) -> Unit,
    ) {
        completionHandler(null)
    }

    override fun webView(
        webView: WKWebView,
        runOpenPanelWithParameters: WKOpenPanelParameters,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (List<*>?) -> Unit,
    ) {
        completionHandler(null)
    }

    override fun webView(
        webView: WKWebView,
        requestMediaCapturePermissionForOrigin: WKSecurityOrigin,
        initiatedByFrame: WKFrameInfo,
        type: WKMediaCaptureType,
        decisionHandler: (WKPermissionDecision) -> Unit,
    ) {
        decisionHandler(WKPermissionDecision.WKPermissionDecisionDeny)
    }

    override fun webView(
        webView: WKWebView,
        requestDeviceOrientationAndMotionPermissionForOrigin: WKSecurityOrigin,
        initiatedByFrame: WKFrameInfo,
        decisionHandler: (WKPermissionDecision) -> Unit,
    ) {
        decisionHandler(WKPermissionDecision.WKPermissionDecisionDeny)
    }
}
