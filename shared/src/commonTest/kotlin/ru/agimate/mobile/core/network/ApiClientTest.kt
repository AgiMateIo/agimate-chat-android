package ru.agimate.mobile.core.network

import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiClientTest {

    @Serializable
    private data class Payload(val value: String)

    @Test
    fun `apiUrl joins the placeholder and keeps the trailing slash`() {
        val builder = io.ktor.client.request.HttpRequestBuilder()
        builder.apiUrl("control/manage/files/?page=0")
        assertEquals(
            "http://origin.invalid/control/manage/files/?page=0",
            builder.url.buildString(),
        )

        val leading = io.ktor.client.request.HttpRequestBuilder()
        leading.apiUrl("/user/me")
        assertEquals("http://origin.invalid/user/me", leading.url.buildString())
    }

    @Test
    fun `requestApi sends method query and json body and decodes the envelope`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":{"value":"ok"}}""") })

        val envelope = requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "some/path/",
            query = mapOf("a" to "1", "skip" to null),
            body = """{"value":"in"}""",
            decode = envelope(Payload.serializer()),
        )

        assertEquals(Payload("ok"), envelope.response)
        val request = capturedRequests(client).single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("/some/path/", request.url.encodedPath)
        assertEquals("a=1", request.url.encodedQuery)
        assertEquals("application/json", request.body.contentType?.toString())
        assertEquals("""{"value":"in"}""", request.bodyText())
    }

    @Test
    fun `a non-success status becomes an api exception with the server message`() = runTest {
        val client = mockClient({
            status(502, """{"error":{"message":"server did not answer"}}""")
        })

        val error = assertIs<ApiException.Server>(assertFailsWith<ApiException> {
            requestApi(client, HttpMethod.Get, "x", decode = envelope(Payload.serializer()))
        })

        assertEquals(502, error.code)
        assertEquals("server did not answer", error.text.let { (it as ru.agimate.mobile.core.ui.text.UiText.Raw).value })
        assertTrue(error.message.orEmpty().contains("server did not answer"))
    }

    @Test
    fun `an unreadable error body falls back to the status code text`() = runTest {
        val client = mockClient({ status(503, "<html>no</html>") })

        val error = assertIs<ApiException.Server>(assertFailsWith<ApiException> {
            requestApi(client, HttpMethod.Get, "x", decode = envelope(Payload.serializer()))
        })
        assertEquals(503, error.code)
    }

    @Test
    fun `a broken connection becomes offline`() = runTest {
        val client = mockClient({ throw IOException("cut") })

        val error = assertIs<ApiException.Offline>(assertFailsWith<ApiException> {
            requestApi(client, HttpMethod.Get, "x", decode = envelope(Payload.serializer()))
        })
        assertTrue(error.cause is IOException)
    }

    @Test
    fun `a malformed success body propagates the serialization error`() = runTest {
        val client = mockClient({ jsonResponse("<html>portal</html>") })

        assertFailsWith<SerializationException> {
            requestApi(client, HttpMethod.Get, "x", decode = envelope(Payload.serializer()))
        }
    }

    @Test
    fun `requestRaw returns every status with its body`() = runTest {
        val client = mockClient({
            if (it.url.encodedPath == "/err") {
                status(409, """{"error":{"message":"concurrent"}}""")
            } else {
                jsonResponse("""{"response":"ok"}""")
            }
        })

        assertEquals(RawResponse(409, """{"error":{"message":"concurrent"}}"""), requestRaw(client, HttpMethod.Post, "err", body = "{}"))
        assertEquals(RawResponse(200, """{"response":"ok"}"""), requestRaw(client, HttpMethod.Get, "ok"))
    }

    @Test
    fun `requestRaw maps a broken connection to offline`() = runTest {
        val client = mockClient({ throw IOException("cut") })

        assertFailsWith<ApiException.Offline> {
            requestRaw(client, HttpMethod.Get, "x")
        }
    }

    @Test
    fun `requestApiContent sends the outgoing content and reuses the error mapping`() = runTest {
        val client = mockClient({
            if (it.url.encodedPath == "/fail") {
                status(400, """{"error":{"message":"bad file"}}""")
            } else {
                jsonResponse("""{"response":{"value":"ok"}}""")
            }
        })
        val content = io.ktor.http.content.TextContent("multipart-ish", io.ktor.http.ContentType.Text.Plain)

        val ok = requestApiContent(
            client,
            HttpMethod.Post,
            "ok",
            content,
            decode = envelope(Payload.serializer()),
        )
        assertEquals(Payload("ok"), ok.response)
        assertEquals("multipart-ish", capturedRequests(client).single().bodyText())

        val error = assertIs<ApiException.BadRequest>(assertFailsWith<ApiException> {
            requestApiContent(client, HttpMethod.Post, "fail", content, decode = envelope(Payload.serializer()))
        })
        assertEquals("bad file", (error.text as ru.agimate.mobile.core.ui.text.UiText.Raw).value)
    }

    @Test
    fun `requestApiContent maps a broken connection to offline`() = runTest {
        val client = mockClient({ throw IOException("cut") })

        assertFailsWith<ApiException.Offline> {
            requestApiContent(
                client,
                HttpMethod.Post,
                "x",
                io.ktor.http.content.TextContent("x", io.ktor.http.ContentType.Text.Plain),
                decode = envelope(Payload.serializer()),
            )
        }
    }

    @Test
    fun `parseApiErrorMessage reads the message and tolerates junk`() {
        assertEquals("нет доступа", parseApiErrorMessage("""{"error":{"message":"нет доступа"}}"""))
        assertEquals(null, parseApiErrorMessage(" "))
        assertEquals(null, parseApiErrorMessage("not json"))
        assertEquals(null, parseApiErrorMessage("""{"error":{}}"""))
    }

    @Test
    fun `apiCall maps io exceptions and keeps cancellation and api exceptions`() = runTest {
        val offline = assertIs<ApiException.Offline>(assertFailsWith<ApiException> {
            apiCall { throw IOException("cut") }
        })
        assertTrue(offline.cause is IOException)

        val original = ApiException.NotFound(ru.agimate.mobile.core.ui.text.uiText("нет"))
        val same = assertFailsWith<ApiException> { apiCall { throw original } }
        assertTrue(same === original)
    }
}
