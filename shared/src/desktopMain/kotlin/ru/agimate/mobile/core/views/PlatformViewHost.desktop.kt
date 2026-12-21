package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonObject

/**
 * Временная реализация фазы 4: показ вью на desktop появится в фазе 5. Пока хост оставляет пустое
 * место и не заводит движок.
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
 * Временная реализация фазы 4: движка для показа вью на desktop нет, вью скрыты флагом
 * `PlatformCapabilities.Desktop.agentViews`.
 */
@Composable
actual fun rememberPlatformViewAvailable(): Boolean = false
