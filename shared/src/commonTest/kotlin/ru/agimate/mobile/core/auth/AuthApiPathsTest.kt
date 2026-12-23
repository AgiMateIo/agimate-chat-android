package ru.agimate.mobile.core.auth

import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.network.unwrap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ORIGIN = "https://api.agimate.io"

/**
 * Вход по паролю и письма. Проверяется то, что формой не видно: приложение обязано представиться
 * `NATIVE`, иначе refresh уйдёт в cookie, которой у приложения нет, и вход кончится парой без
 * второй половины.
 */
class AuthApiPathsTest {

    @Test
    fun `signing in says it is a native client`() = runTest {
        val client = mockClient({
            jsonResponse(
                """
                    {"response":{"accessToken":"a","refreshToken":"r","expiresIn":3600,
                     "sessionId":"s"}}
                """.trimIndent(),
            )
        })
        val api = AuthApi(client)

        val response = api.login(PasswordLoginRequest("user@example.com", "secret", "Pixel 8"))
            .unwrap("вход")

        val request = capturedRequests(client).single()
        assertEquals("/user/auth/login", request.url.encodedPath)
        assertEquals(HttpMethod.Post, request.method)
        val body = request.bodyText()
        assertTrue(body.contains("\"client\":\"NATIVE\""), body)
        assertTrue(body.contains("\"deviceName\":\"Pixel 8\""), body)
        assertEquals(3600, response.expiresIn)
    }

    @Test
    fun `the lifetime of the pair comes from the answer — not from a constant`() {
        val dto = AuthResponseDto(
            accessToken = "a",
            refreshToken = "r",
            expiresIn = 3600,
            sessionId = "s",
        )

        // Девять десятых часа: обновляемся заранее, но не на каждом запросе.
        assertEquals(1_000L + 3_240_000L, dto.toTokens(1_000L, ORIGIN).renewAtMillis)
        // Сервер промолчал о сроке — выдумывать его нельзя, остаётся путь через 401.
        assertEquals(0L, dto.copy(expiresIn = 0).toTokens(1_000L, ORIGIN).renewAtMillis)
    }

    @Test
    fun `both letters go to their own paths`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":"ok"}""") })
        val api = AuthApi(client)

        api.register(RegisterRequest("user@example.com", "Eugene"))
        api.forgotPassword(EmailRequest("user@example.com"))

        val requests = capturedRequests(client)
        assertEquals("/user/auth/register", requests[0].url.encodedPath)
        assertEquals(HttpMethod.Post, requests[0].method)
        assertEquals("/user/auth/password/forgot", requests[1].url.encodedPath)
    }

    @Test
    fun `logout goes to the plain client and tolerates a refusal`() = runTest {
        val client = mockClient({ status(500) })
        val api = AuthApi(client)

        val envelope = api.logout(LogoutRequest("refresh-1"))

        assertEquals(null, envelope.response)
        val request = capturedRequests(client).single()
        assertEquals("/user/oauth2/logout", request.url.encodedPath)
        assertEquals("""{"refreshToken":"refresh-1"}""", request.bodyText())
    }

    @Test
    fun `logout treats empty success bodies as an empty envelope`() = runTest {
        val statuses = ArrayDeque(listOf(204, 205))
        val client = mockClient({ status(statuses.removeFirst()) })
        val api = AuthApi(client)

        repeat(2) {
            assertEquals(null, api.logout(LogoutRequest("refresh-1")).response)
        }
        assertEquals(2, capturedRequests(client).size)
    }

    @Test
    fun `logout decodes a non-empty success envelope`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":"ok"}""") })
        val api = AuthApi(client)

        assertEquals("ok", api.logout(LogoutRequest("refresh-1")).response)
    }
}
