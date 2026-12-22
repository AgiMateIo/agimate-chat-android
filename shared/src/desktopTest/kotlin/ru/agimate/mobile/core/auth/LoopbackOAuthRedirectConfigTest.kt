package ru.agimate.mobile.core.auth

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.platform.Crypto
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.oauth_callback_done
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoopbackOAuthRedirectConfigTest {

    private class FakeCrypto : Crypto {
        private val random = SecureRandom()

        override fun sha256(input: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(input)

        override fun base64UrlNoPad(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        override fun randomBytes(size: Int): ByteArray =
            ByteArray(size).also { random.nextBytes(it) }
    }

    private data class HttpResponse(
        val status: Int,
        val body: String,
        val contentType: String?,
    )

    private fun loopbackTest(
        timeoutMillis: Long = 5_000,
        block: suspend CoroutineScope.(LoopbackOAuthRedirectConfig) -> Unit,
    ): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = LoopbackOAuthRedirectConfig(FakeCrypto(), scope, timeoutMillis)
        try {
            block(config)
        } finally {
            config.closeRound()
            scope.cancel()
        }
    }

    private fun httpGet(uri: String, hostHeader: String? = null): Pair<Int, String> {
        val response = httpGetFull(uri, hostHeader)
        return response.status to response.body
    }

    private fun httpGetFull(uri: String, hostHeader: String? = null): HttpResponse {
        if (hostHeader != null) {
            val url = URI(uri)
            val target = url.rawPath + (url.rawQuery?.let { "?$it" }.orEmpty())
            val raw = rawRequest(url.port, "GET $target HTTP/1.1", hostHeader)
            val status = statusOf(raw)
            val body = raw.substringAfter("\r\n\r\n", "")
            val contentType = raw.lineSequence()
                .drop(1)
                .takeWhile { it.isNotEmpty() }
                .firstOrNull { it.startsWith("Content-Type:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
            return HttpResponse(status, body, contentType)
        }
        val connection = URL(uri).openConnection() as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        connection.requestMethod = "GET"
        connection.useCaches = false
        connection.instanceFollowRedirects = false
        return try {
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResponse(status, body, connection.contentType)
        } finally {
            connection.disconnect()
        }
    }

    private fun rawRequest(
        port: Int,
        requestLine: String,
        host: String,
        extra: String = "",
    ): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 2_000
            val request = buildString {
                append(requestLine).append("\r\n")
                append("Host: ").append(host).append("\r\n")
                if (extra.isNotEmpty()) {
                    append(extra)
                    if (!extra.endsWith("\n")) append("\r\n")
                }
                append("Connection: close\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            return socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).use { it.readText() }
        }
    }

    private fun statusOf(raw: String): Int =
        raw.lineSequence().first().split(" ").getOrNull(1)?.toIntOrNull()
            ?: error("Не разобрали статус ответа: $raw")

    private fun canConnect(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            true
        }
    } catch (_: IOException) {
        false
    }

    private fun stateOf(redirect: String): String {
        val query = URI(redirect).rawQuery
        val value = query.removePrefix("state=")
        return value
    }

    private fun queryParameters(uri: URI): Map<String, String> =
        uri.rawQuery.split("&").associate { part ->
            val index = part.indexOf('=')
            part.substring(0, index) to part.substring(index + 1)
        }

    @Test
    fun `open round returns loopback redirect with a random state`() = loopbackTest { config ->
        assertTrue(config.acceptsLoopbackRedirects)

        val first = config.openRound()
        val firstUri = URI(first)
        assertEquals("http", firstUri.scheme)
        assertEquals("127.0.0.1", firstUri.host)
        assertTrue(firstUri.port > 0)
        assertEquals("/callback", firstUri.path)
        val firstState = queryParameters(firstUri).let { parameters ->
            assertEquals(setOf("state"), parameters.keys)
            parameters.getValue("state")
        }
        assertTrue(
            STATE_PATTERN.matches(firstState),
            "state должен быть 43 символами base64url, был: $firstState",
        )

        val second = config.openRound()
        val secondUri = URI(second)
        val secondState = queryParameters(secondUri).getValue("state")
        assertNotEquals(firstState, secondState)

        val oldStateAgainstNew = httpGet(
            "http://127.0.0.1:${secondUri.port}/callback?state=$firstState&code=old",
        )
        assertEquals(400, oldStateAgainstNew.first)
    }

    @Test
    fun `valid code callback delivers the exact url and closes the listener`() = loopbackTest { config ->
        val redirect = config.openRound()
        val uri = URI(redirect)
        val port = uri.port
        val state = stateOf(redirect)

        val delivered = async { config.callbacks.first() }
        val response = httpGetFull("$redirect&code=one-time-code")

        assertEquals(200, response.status)
        assertEquals("text/plain; charset=utf-8", response.contentType?.lowercase())
        assertEquals(getString(Res.string.oauth_callback_done), response.body)
        val expected = "http://127.0.0.1:$port/callback?state=$state&code=one-time-code"
        assertEquals(expected, withTimeout(3_000) { delivered.await() })

        val after = runCatching { httpGet("$redirect&code=again") }.getOrNull()
        assertTrue(after == null || after.first != 200)
    }

    @Test
    fun `link proof and error callbacks are delivered as well`() {
        loopbackTest { config ->
            val redirect = config.openRound()
            val port = URI(redirect).port
            val state = stateOf(redirect)
            val delivered = async { config.callbacks.first() }
            val response = httpGet("$redirect&link_proof=proof-1&provider=github")
            assertEquals(200, response.first)
            assertEquals(
                "http://127.0.0.1:$port/callback?state=$state&link_proof=proof-1&provider=github",
                withTimeout(3_000) { delivered.await() },
            )
        }
        loopbackTest { config ->
            val redirect = config.openRound()
            val port = URI(redirect).port
            val state = stateOf(redirect)
            val delivered = async { config.callbacks.first() }
            val response = httpGet("$redirect&error=access_denied")
            assertEquals(200, response.first)
            assertEquals(
                "http://127.0.0.1:$port/callback?state=$state&error=access_denied",
                withTimeout(3_000) { delivered.await() },
            )
        }
    }

    @Test
    fun `wrong path method state or reserved params do not finish the round`() = loopbackTest { config ->
        val redirect = config.openRound()
        val uri = URI(redirect)
        val port = uri.port
        val state = stateOf(redirect)
        val host = "127.0.0.1:$port"

        val wrongPath = httpGet("http://127.0.0.1:$port/other?state=$state&code=x")
        assertTrue(wrongPath.first == 404 || wrongPath.first == 400, "wrong path: ${wrongPath.first}")

        val postStatus = statusOf(
            rawRequest(
                port,
                "POST /callback?state=$state&code=x HTTP/1.1",
                host,
                extra = "Content-Length: 0",
            ),
        )
        assertTrue(postStatus == 405 || postStatus == 400, "post: $postStatus")

        assertEquals(400, httpGet("http://127.0.0.1:$port/callback?state=wrong&code=x").first)
        assertEquals(400, httpGet("http://127.0.0.1:$port/callback?state=$state").first)
        assertEquals(
            400,
            httpGet("http://127.0.0.1:$port/callback?state=$state&state=$state&code=x").first,
        )
        assertEquals(
            400,
            httpGet("http://127.0.0.1:$port/callback?state=$state&code=x&next=//evil").first,
        )

        val delivered = async { config.callbacks.first() }
        assertEquals(200, httpGet("$redirect&code=final").first)
        assertEquals(
            "http://127.0.0.1:$port/callback?state=$state&code=final",
            withTimeout(3_000) { delivered.await() },
        )
        assertNull(withTimeoutOrNull(200) { config.callbacks.first() })
    }

    @Test
    fun `callback with foreign host header is rejected`() = loopbackTest { config ->
        val redirect = config.openRound()
        val port = URI(redirect).port
        val state = stateOf(redirect)

        val foreign = rawRequest(
            port,
            "GET /callback?state=$state&code=x HTTP/1.1",
            host = "evil.example",
        )
        assertEquals(400, statusOf(foreign))
        assertFalse(foreign.contains(state))

        val delivered = async { config.callbacks.first() }
        val valid = rawRequest(
            port,
            "GET /callback?state=$state&code=good HTTP/1.1",
            host = "127.0.0.1:$port",
        )
        assertEquals(200, statusOf(valid))
        assertEquals(
            "http://127.0.0.1:$port/callback?state=$state&code=good",
            withTimeout(3_000) { delivered.await() },
        )
    }

    @Test
    fun `close round and replacement close the old listener`() = loopbackTest { config ->
        val first = config.openRound()
        val firstPort = URI(first).port
        config.closeRound()
        withTimeout(3_000) {
            while (canConnect(firstPort)) delay(20)
        }
        assertFalse(canConnect(firstPort))

        val old = config.openRound()
        val oldPort = URI(old).port
        val oldState = stateOf(old)
        val new = config.openRound()
        val newPort = URI(new).port
        val newState = stateOf(new)
        assertNotEquals(oldState, newState)

        if (oldPort != newPort) {
            withTimeout(3_000) {
                while (canConnect(oldPort)) delay(20)
            }
        }

        val rejected = httpGet("http://127.0.0.1:$newPort/callback?state=$oldState&code=old")
        assertEquals(400, rejected.first)
        assertNull(withTimeoutOrNull(200) { config.callbacks.first() })

        val delivered = async { config.callbacks.first() }
        assertEquals(200, httpGet("$new&code=new").first)
        assertEquals(
            "http://127.0.0.1:$newPort/callback?state=$newState&code=new",
            withTimeout(3_000) { delivered.await() },
        )
    }

    @Test
    fun `stale callback from previous round is discarded when a new round opens`() = loopbackTest { config ->
        val first = config.openRound()
        assertEquals(200, httpGet("$first&code=stale").first)

        // URL первого круга лежит в очереди недоставленным; новый круг не должен его отдавать.
        val second = config.openRound()
        val secondPort = URI(second).port
        val secondState = stateOf(second)
        val delivered = async { config.callbacks.first() }
        assertEquals(200, httpGet("$second&code=fresh").first)
        assertEquals(
            "http://127.0.0.1:$secondPort/callback?state=$secondState&code=fresh",
            withTimeout(3_000) { delivered.await() },
        )
    }

    @Test
    fun `cancelled scope closes open listener instead of leaving it bound`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = LoopbackOAuthRedirectConfig(FakeCrypto(), scope, 60_000)
        val redirect = config.openRound()
        val port = URI(redirect).port

        scope.cancel()
        withTimeout(3_000) {
            while (canConnect(port)) delay(20)
        }
        assertFalse(canConnect(port))
    }

    @Test
    fun `round expires after timeout`() = loopbackTest(timeoutMillis = 250) { config ->
        val redirect = config.openRound()
        val port = URI(redirect).port

        withTimeout(3_000) {
            while (canConnect(port)) delay(20)
        }
        assertFalse(canConnect(port))

        val late = runCatching { httpGet("$redirect&code=late") }.getOrNull()
        assertTrue(late == null || late.first != 200)
        assertNull(withTimeoutOrNull(200) { config.callbacks.first() })
    }

    private companion object {
        val STATE_PATTERN = Regex("^[A-Za-z0-9_-]{43}$")
    }
}
