package ru.agimate.mobile.core.views

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.agimate.mobile.core.network.ApiJson

/**
 * Разобранный входящий конверт моста.
 *
 * Отдельный тип вместо колбэков: разбор одинаков на Android и iOS и проверяется обычными тестами
 * без WebView. Всё, что не совпало ни с `hello`, ни с `rpc`, — [Ignore], а не ошибка: мусор из
 * `postMessage` не должен ронять слушатель и терять следующие сообщения.
 */
internal sealed interface ViewBridgeIncoming {
    data object Hello : ViewBridgeIncoming
    data class Rpc(val message: JsonObject) : ViewBridgeIncoming
    data object Ignore : ViewBridgeIncoming
}

/**
 * Разбирает входящий конверт `{"type":"hello"|"rpc","token":…,"message":{…}}`.
 *
 * Токен проверяется до типа: без верного токена сообщение отбрасывается целиком, и ни `hello`,
 * ни `rpc` не получают ответа. Токен и тип обязаны быть строками — число или объект в `token`
 * не совпадает с токеном даже по тексту.
 */
internal fun parseViewBridgeEnvelope(envelope: String, expectedToken: String): ViewBridgeIncoming {
    val parsed = runCatching { ApiJson.parseToJsonElement(envelope) }.getOrNull()
    val message = parsed as? JsonObject ?: return ViewBridgeIncoming.Ignore
    val token = (message["token"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return ViewBridgeIncoming.Ignore
    if (token != expectedToken) return ViewBridgeIncoming.Ignore
    val type = (message["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return ViewBridgeIncoming.Ignore
    return when (type) {
        "hello" -> ViewBridgeIncoming.Hello
        "rpc" -> (message["message"] as? JsonObject)
            ?.let(ViewBridgeIncoming::Rpc) ?: ViewBridgeIncoming.Ignore
        else -> ViewBridgeIncoming.Ignore
    }
}

/**
 * Исходящий конверт моста: ровно `{"type":"rpc","message":<message>}`.
 *
 * Порядок полей фиксирован, потому что формат общий для Android- и iOS-хоста и проверяется
 * как строка.
 */
internal fun encodeViewBridgeRpc(message: JsonObject): String = buildJsonObject {
    put("type", "rpc")
    put("message", message)
}.toString()

/**
 * Строка как валидный JS-литерал для подстановки в `evaluateJavaScript`.
 *
 * Экранируются обратный слэш, обе кавычки, управляющие символы, `<`, `>`, `&` и разделители
 * строк U+2028/U+2029: так литерал нельзя вырвать из строки, разорвать переводом строки или
 * превратить в `</script>` при любом разносе результата. `JSON.parse(<литерал>)` в JS возвращает
 * исходную строку.
 */
internal fun jsStringLiteral(value: String): String = buildString(value.length + 2) {
    append('"')
    for (c in value) {
        when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\'' -> append("\\u0027")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '<' -> append("\\u003c")
            '>' -> append("\\u003e")
            '&' -> append("\\u0026")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> if (c.code < 0x20 || c.code == 0x7F) {
                append("\\u")
                append(c.code.toString(16).padStart(4, '0'))
            } else {
                append(c)
            }
        }
    }
    append('"')
}
