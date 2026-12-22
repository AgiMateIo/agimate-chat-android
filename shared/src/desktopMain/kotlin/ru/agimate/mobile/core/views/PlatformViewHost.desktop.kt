package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonObject

/**
 * Desktop-реализация [PlatformViewHost]: движка для показа вью на desktop нет, поэтому хост
 * оставляет пустое место. Вью скрыты флагом `PlatformCapabilities.Desktop.agentViews`; выбор
 * и подключение движка (например, CEF) — отдельный дизайн, а не часть миграции на KMP.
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
 * Движка для показа вью на desktop нет, поэтому `false`: вью скрыты флагом
 * `PlatformCapabilities.Desktop.agentViews`.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean = false
