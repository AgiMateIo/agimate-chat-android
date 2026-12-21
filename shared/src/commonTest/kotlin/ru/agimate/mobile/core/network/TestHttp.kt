package ru.agimate.mobile.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers

/**
 * Обработчик запроса в MockEngine: тот же приём, что у сокета в тестах, только без сети.
 * Получает и [MockRequestHandleScope] (чтобы отвечать `respond`/`jsonResponse`), и сам запрос.
 */
typealias MockHandler = suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData

/**
 * Клиент на MockEngine с набором плагинов. Плагины ставятся в том порядке, в каком перечислены,
 * — снаружи внутрь, как и в [NetworkModule].
 */
fun mockClient(
    handler: MockHandler,
    vararg plugins: ClientPlugin<Unit>,
): HttpClient = HttpClient(MockEngine) {
    engine {
        // Unconfined, чтобы запрос выполнялся в том же диспетчере, что и тест: иначе
        // `runCurrent()`/`advanceUntilIdle()` не дожидаются ответа MockEngine.
        dispatcher = Dispatchers.Unconfined
        addHandler { request -> handler(this, request) }
    }
    plugins.forEach { install(it) }
}

/** Ответ с JSON-телом и `Content-Type: application/json`; код по умолчанию — 200. */
fun MockRequestHandleScope.jsonResponse(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    headers: Headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
): HttpResponseData = respond(body, status, headers)

/** Короткая запись ответа с произвольным кодом и JSON-телом. */
fun MockRequestHandleScope.status(
    code: Int,
    body: String = "",
): HttpResponseData = respond(
    body,
    HttpStatusCode.fromValue(code),
    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
)

/** Все запросы, реально дошедшие до движка, — с учётом повторов. */
fun capturedRequests(client: HttpClient): List<HttpRequestData> =
    (client.engine as MockEngine).requestHistory

/** Текст тела отправленного запроса. */
suspend fun HttpRequestData.bodyText(): String = body.toByteArray().decodeToString()
