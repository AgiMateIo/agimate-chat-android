package ru.agimate.mobile.core.views

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonObject

/**
 * Данные вызова для inline-вью: аргументы модели и `CallToolResult`, когда вызов осел.
 *
 * [input] всегда объект — пустые аргументы тоже аргументы. [result] `null`, пока вызов идёт.
 */
data class ViewCallData(
    val input: JsonObject,
    val result: JsonObject?,
)

/**
 * Платформенный хост вью в Compose: песочница, мост и протокол.
 *
 * Вью — чужой документ, поэтому показ устроен по-разному на платформах: на Android это WebView,
 * на desktop движка вью нет и хост оставляет пустое место (`agentViews = false`). Экран работает
 * только с этой общей точкой входа и не знает, какой движок под ней.
 */
@Composable
expect fun PlatformViewHost(
    content: String,
    policy: ViewPolicy = ViewCsp.policy(null),
    hostContext: ViewHostContext,
    background: Color,
    onCallTool: suspend (String, JsonObject) -> JsonObject,
    /** `null` — ссылка открыта; иначе — текст ошибки для страницы. */
    onOpenLink: suspend (String) -> String?,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Данные вызова для inline; лаунчер и полный экран их не передают. */
    toolCall: ViewCallData? = null,
    /** Куда страница просит высоту; лаунчер и полный экран это игнорируют. */
    onResize: (Double) -> Unit = {},
)

/**
 * Есть ли на платформе системный движок для показа вью. Проверка дешёвая и делается один раз
 * на экран: без движка страницу нечем показать и незачем пересоздавать.
 */
@Composable
expect fun rememberPlatformViewAvailable(): Boolean
