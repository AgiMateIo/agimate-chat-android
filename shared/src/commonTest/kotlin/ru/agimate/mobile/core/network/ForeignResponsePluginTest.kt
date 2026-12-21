package ru.agimate.mobile.core.network

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ForeignResponsePluginTest {

    private val client = mockClient(
        handler = { request ->
            when (request.url.encodedPath) {
                "/portal" -> respond(
                    "<!DOCTYPE html><html><body>Sign in to continue</body></html>",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
                )
                "/json" -> respond(
                    """{"response":{"id":"1"}}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/json-charset" -> respond(
                    """{"response":null}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"),
                )
                "/empty" -> respond("", HttpStatusCode.NoContent)
                "/bad-gateway" -> respond(
                    "<html><body>Bad gateway</body></html>",
                    HttpStatusCode.BadGateway,
                    headersOf(HttpHeaders.ContentType, "text/html"),
                )
                else -> status(404)
            }
        },
        foreignResponsePlugin(),
    )

    /**
     * Портал отвечает страницей входа с кодом 200. До этой проверки такой ответ доходил до
     * сериализатора и убивал процесс — из потока OkHttp его ловить некому.
     */
    @Test
    fun `a captive portal page becomes a connection error`() = runTest {
        val error = assertFailsWith<IOException> {
            client.get("http://origin.invalid/portal")
        }
        assertTrue(error.message.orEmpty().contains("ответ не от API: 200"))
        assertTrue(error.message.orEmpty().contains("text/html"))
    }

    @Test
    fun `a normal json answer passes through`() = runTest {
        assertEquals(HttpStatusCode.OK, client.get("http://origin.invalid/json").status)
    }

    /** Кодировка в типе — обычное дело, и отличать по строке целиком было бы ошибкой. */
    @Test
    fun `json with a charset passes through`() = runTest {
        assertEquals(HttpStatusCode.OK, client.get("http://origin.invalid/json-charset").status)
    }

    /** Ответ без тела законен: у него нет и типа содержимого. */
    @Test
    fun `an empty answer passes through`() = runTest {
        assertEquals(HttpStatusCode.NoContent, client.get("http://origin.invalid/empty").status)
    }

    /**
     * Ошибки разбирает `ApiException`, и текст ошибки бывает каким угодно. Подменять их сетевой
     * ошибкой значило бы прятать причину: 502 с html-страницей прокси — всё же ответ о сервере.
     */
    @Test
    fun `an html error page is left to the error handling`() = runTest {
        assertEquals(HttpStatusCode.BadGateway, client.get("http://origin.invalid/bad-gateway").status)
    }

    @Test
    fun `a portal page is retried by the outer retry plugin only for safe methods`() = runTest {
        var calls = 0
        val client = mockClient(
            {
                calls++
                respond(
                    "<html>portal</html>",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html"),
                )
            },
            retryPlugin(delaysMillis = listOf(0, 0)),
            foreignResponsePlugin(),
        )

        assertFailsWith<IOException> { client.get("http://origin.invalid/portal") }
        assertEquals(3, calls, "GET повторяется по общему правилу")
    }
}
