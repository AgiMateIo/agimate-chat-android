package ru.agimate.mobile.core.views

import kotlinx.serialization.json.JsonObject

/**
 * Мост iOS-хоста: разбирает входящие конверты тем же кодеком, что и Android.
 *
 * Токен проверяется в [parseViewBridgeEnvelope] до типа, поэтому сообщение из чужого документа
 * или без верного токена не вызывает ни одного колбэка.
 */
internal class IosViewBridge(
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

/**
 * Что из `WKScriptMessage` считается сообщением обёртки, и текст его тела.
 *
 * Проверка вынесена в чистую функцию, чтобы её можно было проверить без WebKit: имя канала,
 * главный фрейм, точный origin (`agimateview` + `views`, равенством, без поддоменов) и строковое
 * тело. Всё остальное — `null`: чужой фрейм или чужой хост не должны говорить с нативом.
 */
internal fun allowedIosViewMessage(
    name: String?,
    isMainFrame: Boolean,
    originProtocol: String?,
    originHost: String?,
    body: Any?,
): String? {
    if (name != IosViewWrapper.BRIDGE_NAME) return null
    if (!isMainFrame) return null
    if (originProtocol != IosViewWrapper.SCHEME) return null
    if (originHost != IosViewWrapper.HOST) return null
    return body as? String
}
