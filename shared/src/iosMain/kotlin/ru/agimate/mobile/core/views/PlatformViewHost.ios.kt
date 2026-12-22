package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonObject

/**
 * Временная заглушка до Task 5: `WKWebView`-хост вью ещё не подключён, поэтому хост оставляет
 * пустое место.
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
    Box(modifier)
}

/**
 * Временная заглушка до Task 5: движка вью на iOS пока нет, поэтому `false`.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean = false
