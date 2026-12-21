package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.DEFAULT_PORT
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.encodedPath
import ru.agimate.mobile.core.platform.Logger

/**
 * Логи HTTP-заголовков в отладке.
 *
 * В релизе не логируется ничего. В отладке — метод, адрес и заголовки запроса/ответа: с вычеркнутым
 * `Authorization` они безопасны и говорят больше, чем строка запроса, а тела не логируются вовсе,
 * чтобы в logcat не попал текст переписки или токенов. Query-строка адреса заменяется на
 * `<redacted>`: в подписанных ссылках на файлы и токенах в параметрах лежат секреты, которым в лог
 * нельзя даже в debug.
 *
 * Логирование стоит в `on(Send)`, а не в `onRequest`: повторы [retryPlugin] идут мимо `onRequest`,
 * и иначе в лог попала бы только первая попытка. Внутри остальных плагинов, поэтому видит
 * подставленные ими origin и заголовки.
 */
fun loggingPlugin(logger: Logger, debug: Boolean): ClientPlugin<Unit> =
    createClientPlugin("AgiLogging") {
        if (!debug) return@createClientPlugin
        on(Send) { request ->
            logger.debug(
                TAG,
                "→ ${request.method.value} ${maskedUrl(request.url)} ${maskedHeaders(request.headers.build())}",
            )
            val call = proceed(request)
            val response = call.response
            logger.debug(
                TAG,
                "← ${response.status.value} ${maskedHeaders(response.headers)}",
            )
            call
        }
    }

private const val TAG = "HTTP"
private const val REDACTED = "<redacted>"

/**
 * Адрес для лога: схема, хост, порт и путь как есть, без данных пользователя.
 *
 * Строка собирается по компонентам, а не режется по `?`: так из лога не попадают ни
 * `user:pass@` (данные пользователя в URL), ни фрагмент. Query и фрагмент заменяются на
 * `<redacted>` целиком — в них тоже могут лежать токены.
 */
private fun maskedUrl(url: URLBuilder): String = buildString {
    append(url.protocol.name)
    append("://")
    append(url.host)
    if (url.port != DEFAULT_PORT && url.port != url.protocol.defaultPort) {
        append(':')
        append(url.port)
    }
    val path = url.encodedPath
    if (path.isNotBlank() && !path.startsWith('/')) append('/')
    append(path)
    if (!url.parameters.isEmpty()) append("?$REDACTED")
    if (url.encodedFragment.isNotEmpty()) append("#$REDACTED")
}

private fun maskedHeaders(headers: Headers): String =
    headers.entries().joinToString("; ") { (name, values) ->
        val secret = name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
            name.equals(HttpHeaders.ProxyAuthorization, ignoreCase = true) ||
            name.equals(HttpHeaders.Cookie, ignoreCase = true) ||
            name.equals(HttpHeaders.SetCookie, ignoreCase = true)
        val shown = if (secret) values.map { REDACTED } else values
        "$name: ${shown.joinToString(", ")}"
    }
