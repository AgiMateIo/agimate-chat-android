package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.serialization.json.JsonObject

/**
 * iOS-хост вью на `WKWebView`.
 *
 * Шаблон обёртки читается из Compose Resources асинхронно (`produceState`): пока его нет, хост
 * держит пустое место. Контроллер живёт столько же, сколько `UIKitView`, и снимается в
 * `onRelease`; лямбды экрана читаются через `rememberUpdatedState`, чтобы рекомпозиция не
 * пересоздавала `WKWebView` и не сжигала одноразовую выдачу документов.
 *
 * `UIKitView` ключуется личностью контроллера: `factory` вызывается один раз на узел, поэтому
 * без `key(controller)` смена ключей `remember` создала бы новый `WKWebView`, который никто не
 * показал бы, и оставила бы старый контроллер с обработчиками на экране. С `key(controller)` старый
 * узел снимается и получает `onRelease`, а новый `UIKitView` показывает новый `webView`.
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
    val template by produceState<String?>(null) {
        value = loadViewHostTemplate()
    }
    val ready = template
    if (ready == null) {
        Box(modifier)
        return
    }
    val scope = rememberCoroutineScope()
    val currentOnCallTool by rememberUpdatedState(onCallTool)
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    val currentOnRendererGone by rememberUpdatedState(onRendererGone)
    val currentOnResize by rememberUpdatedState(onResize)

    val controller = remember(hostContext, content, background, policy) {
        IosViewHostController(
            template = ready,
            content = content,
            policy = policy,
            hostContext = hostContext,
            background = background,
            onCallTool = { name, arguments -> currentOnCallTool(name, arguments) },
            onOpenLink = { url -> currentOnOpenLink(url) },
            onRendererGone = { currentOnRendererGone() },
            scope = scope,
            toolCall = toolCall,
            onResize = { currentOnResize(it) },
        )
    }
    LaunchedEffect(controller) {
        controller.start()
    }

    key(controller) {
        UIKitView(
            factory = { controller.webView },
            modifier = modifier,
            update = { controller.updateToolCall(toolCall) },
            onRelease = { controller.release() },
        )
    }
}

/**
 * `WKWebView` есть на всех поддерживаемых версиях iOS, поэтому движок доступен всегда.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean = true
