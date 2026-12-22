package ru.agimate.mobile.core.auth

import io.ktor.client.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.testing.FakeTokenStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Самая дорогая ошибка в этом приложении — неверная работа с ротацией refresh-токена: она либо
 * разлогинивает человека на ровном месте, либо гасит ему сессию как кражу. Поэтому здесь проверяется
 * именно поведение, а не форма запроса.
 */
class TokenRefresherTest {

    private val initial = AuthTokens("access-1", "refresh-1", "session-1")

    private fun tokenResponse(access: String, refresh: String) = """
        {"response":{"accessToken":"$access","refreshToken":"$refresh",
         "refreshTokenId":"rid","expiresIn":3600,"sessionId":"session-1"}}
    """.trimIndent()

    private fun api(client: HttpClient) = AuthApi(client)

    private fun refresher(
        store: TokenStore,
        client: HttpClient,
        clock: TokenRefresher.Clock = TokenRefresher.Clock.System,
    ) = TokenRefresher(store, { api(client) }, clock)

    private fun apiClient(handler: MockHandler): HttpClient = mockClient(handler)

    @Test
    fun `renewal ahead of time waits for nine tenths of the lifetime`() = runTest {
        // Час жизни: обновляться пора в 3 240 000, не раньше.
        val store = FakeTokenStore(initial.copy(renewAtMillis = 3_240_000))
        val client = apiClient({ status(500) })
        val refresher = refresher(store, client, clock = { 3_239_000 })

        val outcome = refresher.refreshIfDue()

        assertEquals(0, capturedRequests(client).size)
        assertEquals(TokenRefresher.Outcome.Refreshed("access-1"), outcome)
    }

    @Test
    fun `renewal ahead of time happens once the moment has come`() = runTest {
        val store = FakeTokenStore(initial.copy(renewAtMillis = 3_240_000))
        val client = apiClient({ jsonResponse(tokenResponse("access-2", "refresh-2")) })

        val outcome = refresher(store, client, clock = { 3_240_001 }).refreshIfDue()

        assertEquals(1, capturedRequests(client).size)
        assertEquals(TokenRefresher.Outcome.Refreshed("access-2"), outcome)
    }

    @Test
    fun `a pair saved without a lifetime is left to the 401 path`() = runTest {
        // Так выглядит пара, сохранённая прошлой версией приложения: срока рядом с ней нет, и
        // выдумывать его нельзя — обновление по 401 работало и без него.
        val client = apiClient({ status(500) })
        val outcome = refresher(FakeTokenStore(initial), client, clock = { Long.MAX_VALUE }).refreshIfDue()

        assertEquals(0, capturedRequests(client).size)
        assertEquals(TokenRefresher.Outcome.Refreshed("access-1"), outcome)
    }

    @Test
    fun `parallel 401s produce a single refresh request`() = runTest {
        val store = FakeTokenStore(initial)
        val client = apiClient({ jsonResponse(tokenResponse("access-2", "refresh-2")) })

        // Один рефрешер на всех — именно он и обязан свести пять попыток в одну.
        val refresher = refresher(store, client)
        val outcomes = List(5) { async { refresher.refresh("access-1") } }.awaitAll()

        // Пять параллельных попыток — но обновление однопоточное, значит на сервер ушёл один запрос.
        assertEquals(1, capturedRequests(client).size)
        assertTrue(outcomes.all { it is TokenRefresher.Outcome.Refreshed })
        assertEquals("access-2", store.load()?.accessToken)
    }

    @Test
    fun `waiter that lost the race retries with the already refreshed token`() = runTest {
        val store = FakeTokenStore(initial)
        val client = apiClient({ jsonResponse(tokenResponse("access-2", "refresh-2")) })
        val refresher = refresher(store, client)

        val first = refresher.refresh("access-1")
        // Второй пришёл со старым токеном, когда обновление уже случилось — запрос не нужен.
        val second = refresher.refresh("access-1")

        assertEquals(1, capturedRequests(client).size)
        assertEquals(TokenRefresher.Outcome.Refreshed("access-2"), first)
        assertEquals(TokenRefresher.Outcome.Refreshed("access-2"), second)
    }

    @Test
    fun `409 is retried — not treated as a logout`() = runTest {
        val store = FakeTokenStore(initial)
        var calls = 0
        val client = apiClient {
            calls++
            if (calls == 1) {
                status(409, """{"error":{"message":"concurrent"}}""")
            } else {
                jsonResponse(tokenResponse("access-2", "refresh-2"))
            }
        }

        val outcome = refresher(store, client).refresh("access-1")

        assertEquals(TokenRefresher.Outcome.Refreshed("access-2"), outcome)
        assertFalse(store.cleared, "409 не должен разлогинивать")
        assertEquals(2, capturedRequests(client).size)
    }

    @Test
    fun `403 wipes the tokens and sends the user to sign-in`() = runTest {
        val store = FakeTokenStore(initial)
        val client = apiClient({ status(403, """{"error":{"message":"revoked"}}""") })

        val outcome = refresher(store, client).refresh("access-1")

        assertEquals(TokenRefresher.Outcome.SessionDead, outcome)
        assertTrue(store.cleared)
        assertEquals(null, store.load())
    }

    @Test
    fun `401 on refresh is also a dead session`() = runTest {
        val store = FakeTokenStore(initial)
        val client = apiClient({ status(401, """{"error":{"message":"no token"}}""") })

        assertEquals(TokenRefresher.Outcome.SessionDead, refresher(store, client).refresh("access-1"))
        assertTrue(store.cleared)
    }

    @Test
    fun `lost response is retried with the very same refresh token`() = runTest {
        val store = FakeTokenStore(initial)
        var calls = 0
        val bodies = mutableListOf<String>()
        // Ответ не доехал: соединение оборвано на старте запроса.
        val client = apiClient { request ->
            calls++
            bodies += request.bodyText()
            if (calls == 1) throw IOException("cut") else jsonResponse(tokenResponse("access-2", "refresh-2"))
        }

        val outcome = refresher(store, client).refresh("access-1")

        assertEquals(TokenRefresher.Outcome.Refreshed("access-2"), outcome)
        assertFalse(store.cleared, "сетевая ошибка — не повод начинать вход заново")

        // Обе попытки обязаны нести один и тот же токен: сервер держит окно на повтор ровно для
        // этого, а новый токен взять неоткуда.
        assertEquals(2, calls)
        assertTrue(bodies.all { it.contains("refresh-1") }, bodies.toString())
    }

    @Test
    fun `outside the retry window a lost response stops being retried`() = runTest {
        val store = FakeTokenStore(initial)
        // Часы прыгают на две минуты вперёд сразу после первой попытки: окно повтора закрыто.
        var calls = 0
        var requests = 0
        val clock = TokenRefresher.Clock { if (calls++ == 0) 0L else 120_000L }
        val client = apiClient({ requests++; throw IOException("cut") })

        val outcome = refresher(store, client, clock).refresh("access-1")

        assertEquals(TokenRefresher.Outcome.Offline, outcome)
        assertFalse(store.cleared, "токены целы: запрос мог не дойти до сервера вовсе")
        assertEquals(1, requests)
    }

    @Test
    fun `without stored tokens there is nothing to refresh`() = runTest {
        val store = FakeTokenStore(null)
        val client = apiClient({ status(500) })
        assertEquals(TokenRefresher.Outcome.NotSignedIn, refresher(store, client).refresh(null))
        assertEquals(0, capturedRequests(client).size)
    }

    /**
     * Портал гостиничного Wi-Fi отвечает страницей входа с кодом 200. Разбор такого тела бросает
     * своё исключение, и раньше оно уходило из обновления наружу: у планового — в корневую
     * корутину, у обновления по 401 — прямо в поток OkHttp. И то и другое убивало процесс.
     *
     * Здесь проверяется именно это: ответ негодный, обновление кончается «связи нет», токены целы,
     * наружу ничего не летит. Транспорт такую подмену отсекает раньше
     * (см. `ForeignResponsePluginTest`), но обновление токенов обязано держать и само.
     */
    @Test
    fun `an unparseable answer does not escape the refresher`() = runTest {
        val store = FakeTokenStore(initial)
        var calls = 0
        val clock = TokenRefresher.Clock { if (calls++ == 0) 0L else 120_000L }
        val client = apiClient {
            status(200, "<!DOCTYPE html><html><body>Sign in to continue</body></html>")
        }

        val outcome = refresher(store, client, clock).refresh("access-1")

        assertEquals(TokenRefresher.Outcome.Offline, outcome)
        assertFalse(store.cleared, "до сервера запрос не дошёл — разлогинивать не за что")
    }
}
