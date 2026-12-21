package ru.agimate.mobile.core.views

import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonObject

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
    AgentViewHost(
        content = content,
        policy = policy,
        hostContext = hostContext,
        background = background,
        onCallTool = onCallTool,
        onOpenLink = onOpenLink,
        onRendererGone = onRendererGone,
        modifier = modifier,
        toolCall = toolCall,
        onResize = onResize,
    )
}

/**
 * На Android вью показывает системный WebView. Нет его пакета — показывать нечего: проверка
 * дешёвая и делается один раз на экран.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean =
    remember { WebView.getCurrentWebViewPackage() != null }
