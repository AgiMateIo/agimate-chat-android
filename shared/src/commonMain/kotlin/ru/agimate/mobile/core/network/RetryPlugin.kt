package ru.agimate.mobile.core.network

import io.ktor.client.call.HttpClientCall
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.utils.io.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.IOException

/**
 * Повтор на транзиентных ответах: `5xx` и `429`, а также на обрыве связи.
 *
 * **Только для идемпотентных запросов.** Отправка сообщения — `POST`, и синхронный: таймаут
 * прокси легко принять за сбой, а слепой повтор задвоил бы реплику в переписке. Поэтому
 * повторяются только `GET` и `HEAD` — листинги и история, где повтор безвреден.
 *
 * Стоит снаружи остальных плагинов: каждая попытка заново проходит подстановку origin,
 * `Authorization` и `Accept-Language`. Тело ответа перед повтором закрывается, иначе соединение
 * не вернётся в пул.
 *
 * @param delaysMillis паузы между попытками; в тестах передаются нули, чтобы не ждать вживую.
 * @param retryOnStatus false оставляет только обрывы (так ходит `FileClient`: статусы не повторяет).
 */
fun retryPlugin(
    delaysMillis: List<Long> = listOf(500, 1000),
    maxAttempts: Int = 3,
    retryOnStatus: Boolean = true,
): ClientPlugin<Unit> = createClientPlugin("AgiRetry") {
    on(Send) { request ->
        if (request.method != HttpMethod.Get && request.method != HttpMethod.Head) {
            return@on proceed(request)
        }
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }

        var attempt = 0
        var lastCall: HttpClientCall? = null
        while (true) {
            attempt++
            if (attempt > 1) {
                lastCall?.response?.bodyAsChannel()?.cancel()
                lastCall = null
                val wait = delaysMillis.getOrElse(attempt - 2) { delaysMillis.lastOrNull() ?: 0L }
                if (wait > 0) delay(wait)
            }

            val call = try {
                proceed(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (attempt >= maxAttempts) throw e
                continue
            }

            val status = call.response.status.value
            val retryable = retryOnStatus && (status == 429 || status in 500..599)
            if (retryable && attempt < maxAttempts) {
                lastCall = call
                continue
            }
            return@on call
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }
}
