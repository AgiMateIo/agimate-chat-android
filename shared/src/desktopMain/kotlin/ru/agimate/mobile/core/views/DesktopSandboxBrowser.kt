package ru.agimate.mobile.core.views

import androidx.compose.ui.graphics.Color
import java.awt.Component
import java.net.URI
import java.net.URISyntaxException
import java.util.Vector
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.cef.CefApp
import org.cef.CefClient
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.browser.CefRequestContext
import org.cef.callback.CefBeforeDownloadCallback
import org.cef.callback.CefContextMenuParams
import org.cef.callback.CefDownloadItem
import org.cef.callback.CefDownloadItemCallback
import org.cef.callback.CefFileDialogCallback
import org.cef.callback.CefJSDialogCallback
import org.cef.callback.CefMenuModel
import org.cef.handler.CefContextMenuHandlerAdapter
import org.cef.handler.CefDialogHandler
import org.cef.handler.CefDownloadHandlerAdapter
import org.cef.handler.CefJSDialogHandler
import org.cef.handler.CefJSDialogHandlerAdapter
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefRequestContextHandlerAdapter
import org.cef.handler.CefRequestHandler
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.handler.CefResourceHandler
import org.cef.handler.CefResourceRequestHandler
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.misc.StringRef
import org.cef.network.CefRequest
import org.cef.network.CefResponse
import ru.agimate.mobile.core.platform.Logger

/**
 * Извлечённые из URL схема, хост и порт — вход общего [decideViewResourceRequest].
 *
 * Локальные схемы (`data:`, `blob:`, `about:`) не разбираются дальше: такие URL могут содержать
 * символы, которые `URI` не принимает, а решение по ним всё равно `ALLOW_LOCAL`. Нераспознанный
 * URL даёт `scheme = null`, и общее правило отсекает его (`BLOCK`).
 */
internal data class DesktopUrlParts(
    val scheme: String?,
    val host: String?,
    val port: Int,
)

internal fun parseDesktopUrl(url: String): DesktopUrlParts {
    val colon = url.indexOf(':')
    if (colon <= 0) return DesktopUrlParts(null, null, -1)
    val scheme = url.substring(0, colon)
    if (!scheme.first().isLetter() || !scheme.all { it.isLetterOrDigit() || it in "+-." }) {
        return DesktopUrlParts(null, null, -1)
    }
    if (scheme.equals("data", ignoreCase = true) ||
        scheme.equals("blob", ignoreCase = true) ||
        scheme.equals("about", ignoreCase = true)
    ) {
        return DesktopUrlParts(scheme, null, -1)
    }
    return try {
        val uri = URI(url)
        DesktopUrlParts(uri.scheme, uri.host, if (uri.port >= 0) uri.port else -1)
    } catch (_: URISyntaxException) {
        DesktopUrlParts(null, null, -1)
    }
}

/**
 * Нижний слой песочницы desktop-вью на CEF.
 *
 * Владеет всем, что делает документ недоверенным: жизненным циклом OSR-браузера, изолированным
 * `CefRequestContext`, перехватом навигации и сети по общим [ViewNavigationRule] и
 * [decideViewResourceRequest], выдачей документов схемы через per-browser `CefRequestHandler`,
 * запретом JS-диалогов, popup'ов, скачиваний, файлового пикера, контекстного меню, внешних
 * протоколов и разрешений. Верхние сеансы (`DesktopViewSession`, предпросмотр HTML) не настраивают
 * браузер повторно и не содержат собственных правил безопасности.
 *
 * Создавать и закрывать браузер нужно на UI-потоке (EDT): так его зовёт Compose, и этого ждёт CEF.
 * `loadURL` выполняется только после `onAfterCreated`: немедленный вызов после `createImmediately()`
 * в JCEF 152 теряется, а ленивое создание из `onPaint` даёт дублирование нативных браузеров.
 * Предполагается успешный `DesktopCefRuntime.app()`: к этому моменту CEF инициализирован и схема
 * зарегистрирована, поэтому конструктор не запускает тяжёлую инициализацию движка.
 */
internal class DesktopSandboxBrowser(
    app: CefApp,
    private val config: Config,
    private val logger: Logger,
) {
    /**
     * Параметры песочницы и конкретного сеанса.
     *
     * @property scheme схема документов сеанса (`agimateview`).
     * @property host ровно один хост своих документов (`views` или `preview`).
     * @property policy CSP-заголовок и точный allow-list сетевых origin.
     * @property navigation общее правило навигации; может запрещать даже внешние ссылки.
     * @property serve выдача документов схемы по точному URL и методу.
     * @property onExternalLink внешняя `https`-ссылка главного фрейма.
     * @property onRendererGone renderer упал или настройки песочницы не применились.
     * @property background цвет фона поверхности до первого кадра.
     */
    class Config(
        val scheme: String,
        val host: String,
        val policy: ViewPolicy,
        val navigation: ViewNavigationRule,
        val serve: (url: String, method: String) -> DesktopDocument,
        val onExternalLink: suspend (String) -> Unit,
        val onRendererGone: () -> Unit,
        val background: Color,
    )

    private val client: CefClient
    private val context: CefRequestContext
    private val resourceRequestHandler: CefResourceRequestHandlerAdapter

    /** Цвет фона поверхности до первого кадра страницы. */
    val background: Color get() = config.background

    /**
     * Браузер создан (`onAfterCreated`) и настройки песочницы применены.
     *
     * [component] нельзя монтировать в UI раньше этого сигнала: в JCEF 152 `createImmediately()`
     * на macOS ставит создание браузера задачей CEF UI-потока, а первый же `paint` GLCanvas видит
     * `isPending_ == false` и запускает второе создание — рождаются два нативных браузера, один из
     * которых не закрывается и не даёт CEF корректно завершиться. Поэтому поверхность ждёт
     * [ready], а не показывает компонент сразу.
     */
    private val readyState = MutableStateFlow(false)

    /** Только для чтения: меняется движком при `onAfterCreated`, читается Compose-поверхностью. */
    val ready: StateFlow<Boolean> = readyState.asStateFlow()

    /** OSR-браузер JCEF (`CefBrowserOsr`), созданный в конструкторе. */
    val browser: CefBrowser

    /** Heavyweight-компонент OSR (`GLCanvas`), который размещает [DesktopCefSurface]. */
    val component: Component

    private val lock = Any()
    private var created = false
    private var closed = false
    private var rendererGoneReported = false
    private var pendingUrl: String? = null

    /**
     * Поверхность хотя бы раз показана. До этого URL не загружается: загрузка документа в
     * ещё не смонтированный/нулевой `SwingPanel` (0×0) оставляет канвас чёрным после показа.
     */
    private var surfaceShown = false
    private var messageRouter: CefMessageRouter? = null

    /** Внешние ссылки: не зависят от жизненного цикла композиции и отменяются в [close]. */
    private val linkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        val createdClient = app.createClient()
        var createdContext: CefRequestContext? = null
        var createdBrowser: CefBrowser? = null
        try {
            // Контекст пустой: все запросы перехватывает per-browser CefRequestHandler клиента.
            val newContext = CefRequestContext.createContext(object : CefRequestContextHandlerAdapter() {})
            createdContext = newContext
            val handler = SandboxResourceRequestHandler()
            createdClient.addRequestHandler(SandboxRequestHandler())
            createdClient.addLifeSpanHandler(SandboxLifeSpanHandler())
            createdClient.addJSDialogHandler(SandboxJSDialogHandler())
            createdClient.addContextMenuHandler(SandboxContextMenuHandler())
            createdClient.addDownloadHandler(SandboxDownloadHandler())
            createdClient.addDialogHandler(SandboxDialogHandler())

            val created = createdClient.createBrowser("about:blank", true, false, newContext)
            createdBrowser = created
            val createdComponent = created.uiComponent
            createdComponent.background = config.background.toAwtColor()
            // Создание сразу: ленивое создание из onPaint в JCEF 152 гоняется и плодит браузеры.
            created.createImmediately()

            client = createdClient
            context = newContext
            resourceRequestHandler = handler
            browser = created
            component = createdComponent
        } catch (throwable: Throwable) {
            // Конструктор бросил — close() не вызовут: снимаем уже созданные нативные ресурсы,
            // иначе клиент/контекст/браузер утекают до конца процесса.
            createdBrowser?.let { browser ->
                runCatching { browser.close(true) }
                    .onFailure { logger.warn(TAG, "Не удалось закрыть браузер после ошибки создания", it) }
            }
            runCatching { createdClient.dispose() }
                .onFailure { logger.warn(TAG, "Не удалось освободить клиент после ошибки создания", it) }
            createdContext?.let {
                runCatching { it.dispose() }
                    .onFailure { logger.warn(TAG, "Не удалось освободить контекст после ошибки создания", it) }
            }
            throw throwable
        }
    }

    /**
     * Загружает [url] в главный фрейм. Адрес запоминается до двух событий: браузер создан
     * (`onAfterCreated`, настройки песочницы применены) и поверхность хотя бы раз показана
     * ([notifySurfaceShown]). Раньше загрузка в 0×0 оставляла канвас чёрным после показа.
     */
    fun start(url: String) {
        val loadNow = synchronized(lock) {
            if (closed) return
            pendingUrl = url
            if (created && surfaceShown) {
                pendingUrl.also { pendingUrl = null }
            } else {
                null
            }
        }
        if (loadNow != null) runOnEdt { load(loadNow) }
    }

    /**
     * Поверхность впервые показана (вызывается из `DesktopCefSurface`, когда `ready` и не
     * скрыта). После этого отложенный [start] загружает документ; повторные вызовы безопасны.
     */
    fun notifySurfaceShown() {
        val url = synchronized(lock) {
            if (closed || surfaceShown) return
            surfaceShown = true
            if (created) pendingUrl.also { pendingUrl = null } else null
        }
        if (url != null) runOnEdt { load(url) }
    }

    /**
     * Выполняет скрипт в главном фрейме; вызов можно делать из любого потока (переносится в EDT).
     *
     * Контракт: вызывать только после того, как документ/страница готовы к сообщениям (страница уже
     * загрузилась и шлёт события моста). До `onAfterCreated` и после [close] вызов молча
     * игнорируется и в очередь не ставится: у JCEF до создания браузера главный фрейм ещё `null`,
     * и нативный вызов падает, а сеанс (Task 6) шлёт сообщения только в ответ на события страницы.
     */
    fun executeJavaScript(script: String) {
        runOnEdt {
            if (!isClosed() && isCreated()) {
                browser.executeJavaScript(script, browser.url, 0)
            }
        }
    }

    /**
     * Ставит единственный мост [CefMessageRouter] на браузер; повторная установка того же или
     * другого роутера игнорируется (второй — с предупреждением в лог).
     *
     * [close] только снимает роутер с клиента; освобождает его (`router.dispose()`) владелец
     * сеанса после [close] — роутером владеет сеанс, а не браузер.
     */
    fun addMessageRouter(router: CefMessageRouter) {
        synchronized(lock) {
            if (closed) return
            val current = messageRouter
            if (current != null) {
                if (current !== router) {
                    logger.warn(TAG, "У браузера уже установлен мост вью; новый игнорируется")
                }
                return
            }
            messageRouter = router
            client.addMessageRouter(router)
        }
    }

    /**
     * Закрывает браузер и освобождает ресурсы; повторный вызов безопасен.
     *
     * Порядок: снять мост → закрыть браузер → освободить клиент → освободить контекст. Клиент
     * освобождается отдельно, иначе он и его обработчики остаются в `CefApp.clients_` до
     * завершения процесса. Снятый роутер здесь не освобождается: `dispose()` вызывает владелец
     * сеанса после [close].
     */
    fun close() {
        val router = synchronized(lock) {
            if (closed) return
            closed = true
            pendingUrl = null
            messageRouter.also { messageRouter = null }
        }
        linkScope.cancel()
        if (router != null) {
            runCatching { client.removeMessageRouter(router) }
                .onFailure { logger.warn(TAG, "Не удалось снять мост вью", it) }
        }
        browser.close(true)
        client.dispose()
        context.dispose()
    }

    private fun handleAfterCreated() {
        if (isClosed()) return
        // Запреты разрешений — до первой загрузки: иначе недоверенный HTML в главном фрейме
        // вызывает системные диалоги TCC macOS (проверено спайком).
        if (!blockPermissions()) {
            reportRendererGone()
            return
        }
        val url = synchronized(lock) {
            if (closed) return
            created = true
            if (surfaceShown) pendingUrl.also { pendingUrl = null } else null
        }
        readyState.value = true
        if (url != null) load(url)
    }

    private fun blockPermissions(): Boolean {
        var ok = true
        for (key in PERMISSION_PREF_KEYS) {
            runCatching { context.setPreference(key, BLOCK_PREFERENCE_VALUE) }
                .onSuccess { error ->
                    if (error != null) {
                        ok = false
                        logger.error(TAG, "Не удалось запретить разрешение $key: $error")
                    }
                }
                .onFailure { throwable ->
                    ok = false
                    logger.error(TAG, "Не удалось запретить разрешение $key", throwable)
                }
        }
        return ok
    }

    private fun reportRendererGone() {
        val notify = synchronized(lock) {
            if (closed || rendererGoneReported) {
                false
            } else {
                rendererGoneReported = true
                true
            }
        }
        if (notify) config.onRendererGone()
    }

    private fun load(url: String) {
        if (!isClosed()) browser.loadURL(url)
    }

    private fun openExternal(url: String) {
        if (isClosed()) return
        linkScope.launch {
            try {
                config.onExternalLink(url)
            } catch (e: CancellationException) {
                throw e
            } catch (throwable: Throwable) {
                logger.warn(TAG, "Не удалось обработать внешнюю ссылку", throwable)
            }
        }
    }

    /** Возвращает `true`, если навигацию нужно отменить. */
    private fun shouldCancelNavigation(url: String, isMainFrame: Boolean): Boolean {
        val parts = parseDesktopUrl(url)
        return when (val decision = config.navigation.decide(parts.scheme, parts.host, url, isMainFrame)) {
            ViewNavigationDecision.Allow -> false
            is ViewNavigationDecision.OpenExternal -> {
                openExternal(decision.url)
                true
            }
            ViewNavigationDecision.Cancel -> true
        }
    }

    private fun isResourceBlocked(url: String): Boolean {
        val parts = parseDesktopUrl(url)
        return decideViewResourceRequest(
            scheme = parts.scheme,
            host = parts.host,
            port = parts.port,
            policy = config.policy,
            ownScheme = config.scheme,
            ownHost = config.host,
        ) == ViewResourceDecision.BLOCK
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private fun isCreated(): Boolean = synchronized(lock) { created }

    private inner class SandboxRequestHandler : CefRequestHandlerAdapter() {
        override fun onBeforeBrowse(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
            userGesture: Boolean,
            isRedirect: Boolean,
        ): Boolean = shouldCancelNavigation(request.url.orEmpty(), frame?.isMain ?: true)

        override fun onOpenURLFromTab(
            browser: CefBrowser?,
            frame: CefFrame?,
            targetUrl: String?,
            userGesture: Boolean,
        ): Boolean = shouldCancelNavigation(targetUrl.orEmpty(), frame?.isMain ?: true)

        override fun getResourceRequestHandler(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
            isNavigation: Boolean,
            isDownload: Boolean,
            requestInitiator: String?,
            disableDefaultHandling: BoolRef,
        ): CefResourceRequestHandler = resourceRequestHandler

        override fun onRenderProcessTerminated(
            browser: CefBrowser?,
            status: CefRequestHandler.TerminationStatus,
            errorCode: Int,
            errorDescription: String?,
        ) {
            logger.warn(TAG, "Renderer завершился: $status ($errorCode) ${errorDescription.orEmpty()}")
            reportRendererGone()
        }
    }

    private inner class SandboxResourceRequestHandler : CefResourceRequestHandlerAdapter() {
        override fun onBeforeResourceLoad(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
        ): Boolean = isResourceBlocked(request.url.orEmpty())

        override fun getResourceHandler(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
        ): CefResourceHandler? {
            val url = request.url.orEmpty()
            val parts = parseDesktopUrl(url)
            val ownScheme = parts.scheme.equals(config.scheme, ignoreCase = true)
            return when {
                ownScheme && parts.host == config.host ->
                    DesktopViewSchemeHandler(config.serve, url, request.method ?: "GET")
                ownScheme -> DesktopViewSchemeHandler.forbidden()
                else -> null
            }
        }

        override fun onResourceRedirect(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
            response: CefResponse,
            newUrl: StringRef,
        ) {
            val redirected = newUrl.get() ?: return
            if (isResourceBlocked(redirected)) {
                // Отменить редирект напрямую нельзя; подменяем цель на локальную пустую страницу,
                // чтобы запрос не ушёл на запрещённый origin.
                logger.warn(TAG, "Заблокирован редирект на неразрешённый адрес")
                newUrl.set(BLOCKED_REDIRECT_TARGET)
            }
        }

        override fun onProtocolExecution(
            browser: CefBrowser?,
            frame: CefFrame?,
            request: CefRequest,
            allowOsExecution: BoolRef,
        ) {
            allowOsExecution.set(false)
        }
    }

    private inner class SandboxLifeSpanHandler : CefLifeSpanHandlerAdapter() {
        override fun onBeforePopup(
            browser: CefBrowser?,
            frame: CefFrame?,
            targetUrl: String?,
            targetFrameName: String?,
        ): Boolean = true

        override fun onAfterCreated(browser: CefBrowser) {
            handleAfterCreated()
        }
    }

    private inner class SandboxJSDialogHandler : CefJSDialogHandlerAdapter() {
        override fun onJSDialog(
            browser: CefBrowser?,
            originUrl: String?,
            dialogType: CefJSDialogHandler.JSDialogType,
            messageText: String?,
            defaultPromptText: String?,
            callback: CefJSDialogCallback,
            suppressMessage: BoolRef,
        ): Boolean {
            // Синхронный callback.Continue внутри обработчика в JCEF 152 вешает страницу;
            // suppressMessage=true + false гасит диалог, JS получает undefined/false/null.
            suppressMessage.set(true)
            return false
        }

        override fun onBeforeUnloadDialog(
            browser: CefBrowser?,
            messageText: String?,
            isReload: Boolean,
            callback: CefJSDialogCallback,
        ): Boolean {
            // Диалог не показываем и сразу подтверждаем уход, но на следующем тике EDT:
            // синхронный Continue в JCEF 152 вешает страницу.
            SwingUtilities.invokeLater { runCatching { callback.Continue(true, "") } }
            return true
        }
    }

    private inner class SandboxContextMenuHandler : CefContextMenuHandlerAdapter() {
        override fun onBeforeContextMenu(
            browser: CefBrowser?,
            frame: CefFrame?,
            params: CefContextMenuParams?,
            model: CefMenuModel,
        ) {
            model.clear()
        }
    }

    private inner class SandboxDownloadHandler : CefDownloadHandlerAdapter() {
        /** Возврат `true` без `callback.Continue`: файл не создаётся. */
        override fun onBeforeDownload(
            browser: CefBrowser?,
            downloadItem: CefDownloadItem?,
            suggestedName: String?,
            callback: CefBeforeDownloadCallback,
        ): Boolean = true

        override fun onDownloadUpdated(
            browser: CefBrowser?,
            downloadItem: CefDownloadItem?,
            callback: CefDownloadItemCallback?,
        ) {
            // Отмена в onBeforeDownload без Continue оставляет элемент inProgress; cancel()
            // завершает его, чтобы записи не копились (проверено спайком).
            if (downloadItem != null && callback != null &&
                downloadItem.isInProgress && !downloadItem.isCanceled
            ) {
                callback.cancel()
            }
        }
    }

    private inner class SandboxDialogHandler : CefDialogHandler {
        /** Возврат `true` без колбэка: системный файловый пикер не открывается. */
        override fun onFileDialog(
            browser: CefBrowser?,
            mode: CefDialogHandler.FileDialogMode,
            title: String?,
            defaultFilePath: String?,
            acceptFilters: Vector<String>?,
            acceptExtensions: Vector<String>?,
            acceptDescriptions: Vector<String>?,
            callback: CefFileDialogCallback?,
        ): Boolean = true
    }

    private companion object {
        const val TAG = "DesktopCef"
        const val BLOCK_PREFERENCE_VALUE = 2
        const val BLOCKED_REDIRECT_TARGET = "about:blank"

        /** В JCEF 152 нет permission-handler'а; `2` = BLOCK в настройках профиля Chromium. */
        val PERMISSION_PREF_KEYS = listOf(
            "profile.default_content_setting_values.media_stream_camera",
            "profile.default_content_setting_values.media_stream_mic",
            "profile.default_content_setting_values.geolocation",
            "profile.default_content_setting_values.notifications",
            "profile.default_content_setting_values.clipboard",
        )
    }
}

private fun Color.toAwtColor(): java.awt.Color = java.awt.Color(red, green, blue, alpha)
