package ru.agimate.mobile.core.network

import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.auth.AuthApi
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.testing.FakeTokenStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthPluginTest {

    private val initial = AuthTokens("access-1", "refresh-1", "session-1")

    private fun tokenBody(access: String, refresh: String) =
        """{"response":{"accessToken":"$access","refreshToken":"$refresh","expiresIn":3600,"sessionId":"session-1"}}"""

    private fun build(
        store: FakeTokenStore,
        resetHandler: MockHandler,
        resourceHandler: MockHandler,
    ): Pair<io.ktor.client.HttpClient, io.ktor.client.HttpClient> {
        val resetClient = mockClient(resetHandler)
        val refresher = TokenRefresher(store, { AuthApi(resetClient) }, clock = { 0L })
        val resourceClient = mockClient(resourceHandler, authPlugin(store, refresher))
        return resourceClient to resetClient
    }

    @Test
    fun `a stored access token goes as a bearer header`() = runTest {
        val store = FakeTokenStore(initial)
        var seen: String? = null
        val (client, _) = build(
            store,
            resetHandler = { status(500) },
            resourceHandler = { request ->
                seen = request.headers[HttpHeaders.Authorization]
                jsonResponse("{}")
            },
        )

        client.get("http://origin.invalid/me")

        assertEquals("Bearer access-1", seen)
    }

    @Test
    fun `a request without tokens carries no authorization header`() = runTest {
        val store = FakeTokenStore(null)
        var seen: String? = null
        var calls = 0
        val (client, resetClient) = build(
            store,
            resetHandler = { status(500) },
            resourceHandler = { request ->
                calls++
                seen = request.headers[HttpHeaders.Authorization]
                jsonResponse("{}")
            },
        )

        client.get("http://origin.invalid/me")

        assertEquals(1, calls)
        assertNull(seen)
        assertEquals(0, capturedRequests(resetClient).size)
    }

    @Test
    fun `401 refreshes once and retries with the new token`() = runTest {
        val store = FakeTokenStore(initial)
        val (client, resetClient) = build(
            store,
            resetHandler = { jsonResponse(tokenBody("access-2", "refresh-2")) },
            resourceHandler = { request ->
                if (request.headers[HttpHeaders.Authorization] == "Bearer access-1") {
                    status(401)
                } else {
                    jsonResponse("""{"response":{"ok":true}}""")
                }
            },
        )

        val response = client.get("http://origin.invalid/me")

        assertEquals(HttpStatusCode.OK, response.status)
        val requests = capturedRequests(client)
        assertEquals(2, requests.size)
        assertEquals("Bearer access-1", requests[0].headers[HttpHeaders.Authorization])
        assertEquals("Bearer access-2", requests[1].headers[HttpHeaders.Authorization])

        val refreshes = capturedRequests(resetClient)
        assertEquals(1, refreshes.size)
        assertEquals("user/oauth2/refresh", refreshes.single().url.encodedPath.trimStart('/'))
        assertEquals("""{"refreshToken":"refresh-1"}""", refreshes.single().bodyText())
        assertEquals("access-2", store.load()?.accessToken)
    }

    @Test
    fun `a second 401 does not trigger a second refresh`() = runTest {
        val store = FakeTokenStore(initial)
        val (client, resetClient) = build(
            store,
            resetHandler = { jsonResponse(tokenBody("access-2", "refresh-2")) },
            resourceHandler = { status(401) },
        )

        val response = client.get("http://origin.invalid/me")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        val requests = capturedRequests(client)
        assertEquals(2, requests.size)
        assertEquals("Bearer access-2", requests[1].headers[HttpHeaders.Authorization])
        assertEquals(1, capturedRequests(resetClient).size)
    }

    @Test
    fun `a dead session returns the original 401 without a retry`() = runTest {
        val store = FakeTokenStore(initial)
        val (client, resetClient) = build(
            store,
            resetHandler = { status(403, """{"error":{"message":"revoked"}}""") },
            resourceHandler = { status(401) },
        )

        val response = client.get("http://origin.invalid/me")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals(1, capturedRequests(client).size)
        assertEquals(1, capturedRequests(resetClient).size)
        assertTrue(store.cleared)
        assertNull(store.load())
    }

    @Test
    fun `an offline refresh returns the original 401 without a retry`() = runTest {
        val store = FakeTokenStore(initial)
        var now = 0L
        val resetClient = mockClient({ throw kotlinx.io.IOException("cut") })
        val refresher = TokenRefresher(store, { AuthApi(resetClient) }, clock = {
            now += 120_000
            now
        })
        val client = mockClient({ status(401) }, authPlugin(store, refresher))

        val response = client.get("http://origin.invalid/me")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals(1, capturedRequests(client).size)
        assertEquals(false, store.cleared)
    }

    @Test
    fun `a 401 on a JSON POST repeats with the same body`() = runTest {
        val store = FakeTokenStore(initial)
        val bodies = mutableListOf<String>()
        val auth = mutableListOf<String?>()
        val (client, _) = build(
            store,
            resetHandler = { jsonResponse(tokenBody("access-2", "refresh-2")) },
            resourceHandler = { request ->
                bodies += request.bodyText()
                auth += request.headers[HttpHeaders.Authorization]
                if (auth.size == 1) status(401) else jsonResponse("""{"response":"ok"}""")
            },
        )

        val response = client.post("http://origin.invalid/messages") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"hello"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("""{"text":"hello"}""", """{"text":"hello"}"""), bodies)
        assertEquals(listOf<String?>("Bearer access-1", "Bearer access-2"), auth)
    }

    @Test
    fun `a 401 on a multipart POST resends the body with the new token`() = runTest {
        val store = FakeTokenStore(initial)
        val bodies = mutableListOf<String>()
        val auth = mutableListOf<String?>()
        val (client, _) = build(
            store,
            resetHandler = { jsonResponse(tokenBody("access-2", "refresh-2")) },
            resourceHandler = { request ->
                bodies += request.bodyText()
                auth += request.headers[HttpHeaders.Authorization]
                if (auth.size == 1) status(401) else jsonResponse("""{"response":{"id":"agf_1"}}""")
            },
        )

        val response = client.post("http://origin.invalid/control/manage/files") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("file", "file-bytes".encodeToByteArray())
                        append("origin", "chat")
                    },
                ),
            )
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf<String?>("Bearer access-1", "Bearer access-2"), auth)
        assertEquals(2, bodies.size)
        bodies.forEach { body ->
            assertTrue(body.contains("file-bytes"), body)
            assertTrue(body.contains("chat"), body)
        }
    }

    @Test
    fun `the plugin refreshes before retrying and keeps the request method`() = runTest {
        val store = FakeTokenStore(initial)
        val methods = mutableListOf<HttpMethod>()
        val (client, _) = build(
            store,
            resetHandler = { jsonResponse(tokenBody("access-2", "refresh-2")) },
            resourceHandler = { request ->
                methods += request.method
                if (methods.size == 1) status(401) else jsonResponse("")
            },
        )

        client.get("http://origin.invalid/listing") { header("X-Test", "1") }

        assertEquals(listOf(HttpMethod.Get, HttpMethod.Get), methods)
        // Заголовок исходного запроса при повторе сохраняется.
        assertEquals(
            "1",
            capturedRequests(client).last().headers["X-Test"],
        )
    }

    @Test
    fun `every retry attempt gets the current authorization header`() = runTest {
        val store = FakeTokenStore(initial)
        var calls = 0
        val seen = mutableListOf<String?>()
        val resetClient = mockClient({ status(500) })
        val refresher = TokenRefresher(store, { AuthApi(resetClient) }, clock = { 0L })
        val client = mockClient(
            { request ->
                calls++
                seen += request.headers[HttpHeaders.Authorization]
                if (calls == 1) status(502) else jsonResponse("{}")
            },
            retryPlugin(delaysMillis = listOf(0, 0)),
            authPlugin(store, refresher),
        )

        client.get("http://origin.invalid/me")

        assertEquals(listOf<String?>("Bearer access-1", "Bearer access-1"), seen)
        assertEquals(2, calls)
    }
}
