package ru.agimate.mobile.core.views

import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonObject

/**
 * Допуск сообщения JS-моста desktop-хоста и текст его тела.
 *
 * Чистая проверка без CEF: главный фрейм, точный origin обёртки (`agimateview://views`, равенство
 * схемы и хоста, без поддоменов, userinfo и явного порта) и строковое тело. Роутер инъецирует
 * `__agimateHostPost` и в `iframe`, поэтому серверная проверка обязательна (проверено спайком).
 * Всё остальное — `null`: чужой фрейм или чужой origin не должны говорить с нативом.
 */
internal fun allowedDesktopViewMessage(isMainFrame: Boolean, frameUrl: String?, body: Any?): String? {
    if (!isMainFrame || frameUrl == null) return null
    val uri = try {
        URI(frameUrl)
    } catch (_: URISyntaxException) {
        return null
    }
    if (uri.scheme != ViewHostAddress.SCHEME) return null
    if (uri.host != ViewHostAddress.HOST) return null
    if (uri.port != -1 || uri.userInfo != null) return null
    return body as? String
}

/**
 * Мост desktop-хоста: разбирает входящие конверты тем же кодеком, что Android и iOS.
 *
 * Токен проверяется в [parseViewBridgeEnvelope] до типа, поэтому сообщение из чужого документа
 * или без верного токена не вызывает ни одного колбэка.
 */
internal class DesktopViewBridge(
    private val token: String,
    private val onHello: () -> Unit,
    private val onRpc: (JsonObject) -> Unit,
) {
    fun handle(envelope: String) {
        when (val incoming = parseViewBridgeEnvelope(envelope, token)) {
            ViewBridgeIncoming.Hello -> onHello()
            is ViewBridgeIncoming.Rpc -> onRpc(incoming.message)
            ViewBridgeIncoming.Ignore -> Unit
        }
    }
}
