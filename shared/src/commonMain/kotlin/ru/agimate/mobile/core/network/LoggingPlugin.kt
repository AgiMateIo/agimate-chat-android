package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import ru.agimate.mobile.core.platform.Logger

/**
 * Логи HTTP-заголовков в отладке.
 *
 * В релизе не логируется ничего. В отладке — метод, адрес и заголовки запроса/ответа: с вычеркнутым
 * `Authorization` они безопасны и говорят больше, чем строка запроса, а тела не логируются вовсе,
 * чтобы в logcat не попал текст переписки или токенов.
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
                "→ ${request.method.value} ${request.url.buildString()} ${maskedHeaders(request.headers.build())}",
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

private fun maskedHeaders(headers: Headers): String =
    headers.entries().joinToString("; ") { (name, values) ->
        val secret = name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
            name.equals(HttpHeaders.Cookie, ignoreCase = true)
        val shown = if (secret) values.map { REDACTED } else values
        "$name: ${shown.joinToString(", ")}"
    }
