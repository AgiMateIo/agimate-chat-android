package ru.agimate.mobile.core.network

import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

class RetryPluginTest {

    private fun client(handler: MockHandler) =
        mockClient(handler, retryPlugin(delaysMillis = listOf(0, 0)))

    @Test
    fun `a transient failure on a listing is retried`() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) status(502) else jsonResponse("ok")
        }

        val response = client.get("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(2, capturedRequests(client).size, "вторая попытка должна была уйти на сервер")
    }

    @Test
    fun `a rate limit is retried too`() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) status(429) else jsonResponse("ok")
        }

        val response = client.get("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(2, capturedRequests(client).size)
    }

    @Test
    fun `attempts are bounded and the last response is returned`() = runTest {
        val client = client { status(503) }

        val response = client.get("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertEquals(3, capturedRequests(client).size, "попыток должно быть ровно три")
    }

    /**
     * Главное правило. Отправка сообщения — POST, и синхронная: таймаут прокси легко принять за
     * сбой, а повтор задвоил бы реплику в переписке.
     */
    @Test
    fun `a post is never retried`() = runTest {
        val client = client { status(502) }

        val response = client.post("http://origin.invalid/messages") { setBody("{}") }

        assertEquals(HttpStatusCode.BadGateway, response.status)
        assertEquals(1, capturedRequests(client).size, "POST повторять нельзя")
    }

    @Test
    fun `a client error is not retried`() = runTest {
        val client = client { status(404) }

        val response = client.get("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals(1, capturedRequests(client).size)
    }

    @Test
    fun `a broken connection is retried for a listing`() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) throw IOException("cut") else jsonResponse("ok")
        }

        val response = client.get("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(2, calls)
    }

    @Test
    fun `the last broken connection is thrown when attempts run out`() = runTest {
        var calls = 0
        val client = client { calls++; throw IOException("cut") }

        val error = try {
            client.get("http://origin.invalid/listing")
            fail("ожидалось IOException")
        } catch (e: IOException) {
            e
        }

        assertEquals("cut", error.message)
        assertEquals(3, calls)
    }

    @Test
    fun `status failures are not retried when status retry is off`() = runTest {
        var calls = 0
        val client = mockClient(
            handler = { calls++; status(503) },
            retryPlugin(delaysMillis = listOf(0, 0), retryOnStatus = false),
        )

        val response = client.get("http://origin.invalid/file")

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertEquals(1, calls)
    }

    @Test
    fun `a head request is retried as well`() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) status(502) else jsonResponse("")
        }

        val response = client.head("http://origin.invalid/listing")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(2, calls)
    }
}
