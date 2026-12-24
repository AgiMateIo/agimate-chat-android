package ru.agimate.mobile.core.views

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.ui.text.resolveText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.views_tool_call_failed

/**
 * Ключ пересоздания сеанса: смена документа, политики, контекста или фона создаёт новый хост и
 * новый токен, как и на iOS. Обновления `toolCall` сюда не входят: их сеанс получает через
 * [DesktopViewSession.updateToolCall] без пересоздания браузера.
 */
private data class DesktopViewRequest(
    val runtime: DesktopCefRuntime?,
    val content: String,
    val policy: ViewPolicy,
    val hostContext: ViewHostContext,
    val background: Color,
)

/**
 * Desktop-хост вью на CEF.
 *
 * Шаблон обёртки, движок и сеанс поднимаются в одном эффекте: пока чего-то нет, хост рисует фон
 * темы, а при отсутствии движка или отказе создания сеанса ровно один раз сообщает
 * [onRendererGone] (не из тела композиции). Сеанс создаётся и освобождается вместе с запросом:
 * смена ключа или уход с экрана закрывают браузер и его контекст. Лямбды экрана читаются через
 * `rememberUpdatedState`, чтобы рекомпозиция не пересоздавала браузер и не сжигала одноразовую
 * выдачу документов.
 *
 * Interop-компонент CEF лежит выше Compose-полотна и фактически не обрезается предками
 * (`clipBounds` Compose 1.13 сжимает AWT-группу, но JOGL-канвас рисует полные границы — проверено
 * живьём). Оверлеи, меню, попапы и диалоги рисуются на том же полотне под канвасом и не получают
 * клики. Поэтому экран-владелец скрывает поверхность через [LocalViewSurfaceHidden], когда она
 * видна не целиком или поверх открыт Compose-оверлей.
 */
@Composable
actual fun PlatformViewHost(
    content: String,
    policy: ViewPolicy,
    hostContext: ViewHostContext,
    background: Color,
    onCallTool: suspend (String, JsonObject) -> JsonObject,
    onOpenLink: suspend (String) -> String?,
    onRendererGone: () -> Unit,
    modifier: Modifier,
    toolCall: ViewCallData?,
    onResize: (Double) -> Unit,
) {
    val runtime = LocalDesktopCefRuntime.current
    val hidden = LocalViewSurfaceHidden.current
    val scope = rememberCoroutineScope()
    val currentOnCallTool = rememberUpdatedState(onCallTool)
    val currentOnOpenLink = rememberUpdatedState(onOpenLink)
    val currentOnRendererGone = rememberUpdatedState(onRendererGone)
    val currentOnResize = rememberUpdatedState(onResize)
    val currentSurfaceHidden = rememberUpdatedState(LocalViewSurfaceHidden.current)
    val currentToolCall = rememberUpdatedState(toolCall)

    // Один guard на хост: ошибка движка, создание сеанса и падение renderer'а сообщаются
    // вызывающему ровно один раз. Из фонового потока CEF колбэк переносится на UI-поток.
    val failureReported = remember { AtomicBoolean(false) }
    val reportRendererGone: () -> Unit = remember {
        {
            if (failureReported.compareAndSet(false, true)) {
                if (SwingUtilities.isEventDispatchThread()) {
                    currentOnRendererGone.value()
                } else {
                    scope.launch { currentOnRendererGone.value() }
                }
            }
        }
    }

    val request = remember(runtime, content, policy, hostContext, background) {
        DesktopViewRequest(runtime, content, policy, hostContext, background)
    }
    // Состояние сеанса привязано к запросу: новый ключ сразу сбрасывает старый сеанс, а
    // DisposableEffect ниже освобождает его до создания следующего.
    val sessionState = remember(request) { mutableStateOf<DesktopViewSession?>(null) }
    val session = sessionState.value
    DisposableEffect(session) {
        onDispose { session?.release() }
    }

    LaunchedEffect(request, hidden) {
        // Пока поверхность скрыта на входе, сеанс не создаём: загрузка в 0×0 и последующее
        // разворачивание оставляют канвас чёрным. Если поверхность скрыли уже после создания, но
        // до ready, DesktopSandboxBrowser.start ждёт первого показа (notifySurfaceShown), а
        // DesktopCefSurface не монтирует SwingPanel нулевым до show. Дальше скрытие/показ
        // работает через нулевой размер уже показанной поверхности.
        if (hidden || failureReported.get() || sessionState.value != null) return@LaunchedEffect
        val activeRuntime = request.runtime
        if (activeRuntime == null) {
            reportRendererGone()
            return@LaunchedEffect
        }
        var created: DesktopViewSession? = null
        try {
            val template = loadViewHostTemplate()
            val app = activeRuntime.app().getOrThrow()
            val newSession = DesktopViewSession(
                app = app,
                hostHtml = template,
                content = request.content,
                hostContext = request.hostContext,
                background = request.background,
                onCallTool = { name, arguments -> currentOnCallTool.value(name, arguments) },
                onOpenLink = { url -> currentOnOpenLink.value(url) },
                onRendererGone = reportRendererGone,
                scope = scope,
                toolErrorText = { error ->
                    (error as? ApiException)?.text?.resolveText()
                        ?: getString(Res.string.views_tool_call_failed)
                },
                policy = request.policy,
                toolCall = currentToolCall.value,
                // Скрытый канвас сжат до 0×0: его size-changed — шум нулевого вьюпорта, а не
                // реальная высота карточки.
                onResize = { height ->
                    if (!currentSurfaceHidden.value) currentOnResize.value(height)
                },
                logger = activeRuntime.logger,
            )
            created = newSession
            if (failureReported.get()) {
                newSession.release()
                return@LaunchedEffect
            }
            newSession.start()
            if (failureReported.get()) {
                newSession.release()
                return@LaunchedEffect
            }
            sessionState.value = newSession
        } catch (cancelled: CancellationException) {
            created?.release()
            throw cancelled
        } catch (error: Throwable) {
            created?.release()
            activeRuntime.logger.error(TAG, "Не удалось запустить хост вью", error)
            reportRendererGone()
            return@LaunchedEffect
        }
    }

    val active = session
    if (active == null) {
        Box(modifier.background(background))
        return
    }
    LaunchedEffect(active, toolCall) {
        active.updateToolCall(toolCall)
    }
    DesktopCefSurface(
        browser = active.browser,
        modifier = modifier.background(background),
    )
}

/**
 * Движок вью на desktop — встроенный CEF: хост считает движок доступным, а если он не поднялся,
 * сообщает `onRendererGone`, и экран показывает ошибку с повтором.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean = true

private const val TAG = "DesktopCef"
