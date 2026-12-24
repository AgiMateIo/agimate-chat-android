package ru.agimate.mobile.core.views

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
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
 * на iOS — `WKWebView`, на desktop — CEF. Экран работает только с этой общей точкой входа и не
 * знает, какой движок под ней.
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

/**
 * Скрыть платформенные heavyweight-поверхности вью на время, когда их нельзя показывать.
 *
 * На desktop компонент interop (канвас CEF) лежит выше Compose-полотна и фактически не
 * обрезается предками: он рисуется поверх шапки, оверлеев, меню, попапов и диалогов, которые
 * Compose Desktop рисует на том же полотне, и перехватывает их клики. Поэтому экран-владелец
 * выставляет `true` под открытым оверлеем, у частично ушедшей за вьюпорт карточки и под
 * HTML-предпросмотром (этап 2); `DesktopCefSurface` читает значение и убирает компонент из
 * отрисовки и hit-testing. Android и iOS значение не читают: их WebView/UIView под
 * Compose-оверлеем не рисуются поверх.
 */
val LocalViewSurfaceHidden = staticCompositionLocalOf { false }
