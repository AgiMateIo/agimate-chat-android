package ru.agimate.mobile.core.network

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.testing.RecordingLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoggingPluginTest {

    private fun handler(): MockHandler = { request ->
        if (request.url.encodedPath == "/secret") {
            respond(
                """{"response":"top-secret-body"}""",
                HttpStatusCode.OK,
                headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.Cookie to listOf("session=response-secret"),
                    HttpHeaders.SetCookie to listOf("sid=response-cookie-secret"),
                ),
            )
        } else {
            jsonResponse("{}")
        }
    }

    @Test
    fun `nothing is logged when debug is off`() = runTest {
        val logger = RecordingLogger()
        val client = mockClient(handler(), loggingPlugin(logger, debug = false))

        client.get("http://origin.invalid/hello")

        assertEquals(emptyList(), logger.entries)
    }

    @Test
    fun `method url and masked headers are logged without bodies`() = runTest {
        val logger = RecordingLogger()
        val client = mockClient(handler(), loggingPlugin(logger, debug = true))

        client.get("http://origin.invalid/secret") {
            header(HttpHeaders.Authorization, "Bearer request-secret")
            header(HttpHeaders.Cookie, "session=request-cookie-secret")
            header(HttpHeaders.ProxyAuthorization, "Basic proxy-secret")
        }

        val text = logger.entries.joinToString("\n") { it.message }
        assertTrue(text.contains("GET"), text)
        assertTrue(text.contains("http://origin.invalid/secret"), text)
        assertTrue(text.contains("<redacted>"), text)
        assertFalse(text.contains("request-secret"), text)
        assertFalse(text.contains("request-cookie-secret"), text)
        assertFalse(text.contains("proxy-secret"), text)
        assertFalse(text.contains("response-secret"), text)
        assertFalse(text.contains("response-cookie-secret"), text)
        assertFalse(text.contains("top-secret-body"), text)
        assertTrue(logger.entries.all { it.tag == "HTTP" && it.level == RecordingLogger.Level.DEBUG })
    }

    @Test
    fun `query values are redacted while path is kept`() = runTest {
        val logger = RecordingLogger()
        val client = mockClient(handler(), loggingPlugin(logger, debug = true))

        client.get("http://origin.invalid/files/report.pdf?token=signed-secret&exp=1700000000&sig=another-secret")

        val text = logger.entries.joinToString("\n") { it.message }
        assertTrue(text.contains("http://origin.invalid/files/report.pdf?<redacted>"), text)
        assertFalse(text.contains("signed-secret"), text)
        assertFalse(text.contains("another-secret"), text)
        assertFalse(text.contains("1700000000"), text)
        assertFalse(text.contains("token="), text)
    }

    @Test
    fun `fragment only url is redacted while path is kept`() = runTest {
        val logger = RecordingLogger()
        val client = mockClient(handler(), loggingPlugin(logger, debug = true))

        client.get("http://origin.invalid/files/report.pdf#access_token=fragment-secret")

        val text = logger.entries.joinToString("\n") { it.message }
        assertTrue(text.contains("http://origin.invalid/files/report.pdf#<redacted>"), text)
        assertFalse(text.contains("fragment-secret"), text)
        assertFalse(text.contains("access_token"), text)
    }

    @Test
    fun `userinfo in url is dropped while host and path are kept`() = runTest {
        val logger = RecordingLogger()
        val client = mockClient(handler(), loggingPlugin(logger, debug = true))

        client.get("http://alice:userinfo-secret@origin.invalid/secret")

        val text = logger.entries.joinToString("\n") { it.message }
        assertTrue(text.contains("http://origin.invalid/secret"), text)
        assertFalse(text.contains("alice"), text)
        assertFalse(text.contains("userinfo-secret"), text)
    }
}
