package ru.agimate.mobile.data.user

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.network.unwrap
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Слэш на конце `GET /user/sessions/` значим — без него 404, и 404 легко списать на «нет данных».
 * У подписок слэша нет. Разбор ответа проверяем здесь же: блок `push` приехал в готовый листинг, и
 * старые поля от него поехать не должны.
 */
class UserApiTest {

    private lateinit var client: HttpClient
    private lateinit var api: UserApi
    private var response: MockHandler = { status(404) }

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> response(this, request) })
        api = UserApi(client)
    }

    private fun ok(body: String) {
        response = { jsonResponse(body) }
    }

    @Test
    fun `sessions listing keeps its trailing slash`() = runTest {
        ok("""{"response":[]}""")
        api.sessions()
        assertEquals("/user/sessions/", capturedRequests(client).single().url.encodedPath)
    }

    @Test
    fun `revoking a session goes to the row id`() = runTest {
        ok("""{"response":"success"}""")
        api.revokeSession("01a00699-8e6e-752e-a6b3-62e110f6f237")
        val request = capturedRequests(client).single()
        assertEquals("DELETE", request.method.value)
        assertEquals("/user/sessions/01a00699-8e6e-752e-a6b3-62e110f6f237", request.url.encodedPath)
    }

    @Test
    fun `a row carries its push subscriptions`() = runTest {
        ok(
            """
                {"response":[
                  {"id":"01a00699-8e6e-752e-a6b3-62e110f6f237",
                   "client":"NATIVE",
                   "deviceLabel":"Pixel 8",
                   "createdAt":"2026-08-15T21:05:21.903002",
                   "lastSeenAt":"2026-08-19T08:41:02.117441",
                   "push":[
                     {"provider":"RUSTORE",
                      "maskedToken":"cV8kQz1p…",
                      "lastSeenAt":"2026-08-19T08:41:03.554120"}]}]}
                """.trimIndent(),
        )

        val row = api.sessions().unwrap("список устройств").single()

        assertEquals("Pixel 8", row.deviceLabel)
        assertEquals("NATIVE", row.client)
        assertEquals("RUSTORE", row.push.single().provider)
        assertEquals("cV8kQz1p…", row.push.single().maskedToken)
        assertTrue(row.push.single().lastSeenAt != null)
    }

    /** Браузерный вход приходит в том же списке, и подписок у него нет. */
    @Test
    fun `a row without push parses as no notifications`() = runTest {
        ok("""{"response":[{"id":"s-1","client":"WEB"}]}""")

        val row = api.sessions().unwrap("список устройств").single()

        assertEquals(emptyList<PushSubscriptionDto>(), row.push)
        assertEquals(null, row.deviceLabel)
    }
}
