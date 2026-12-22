package ru.agimate.mobile.data.webchat

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import kotlin.test.assertEquals

/**
 * Слэш в конце пути значим: `GET .../sessions/` и `POST .../sessions` — разные маршруты, и лишний
 * или недостающий слэш даст 404. Ошибка тихая — 404 легко списать на «нет данных», — поэтому пути
 * зафиксированы тестом.
 *
 * Заодно зафиксирована и граница между семействами: сама переписка живёт в `/manage/sessions`,
 * в `/manage/webchat` остался транспорт. Перепутать их — те же тихие 404.
 */
class WebchatApiPathsTest {

    private lateinit var client: HttpClient
    private lateinit var api: WebchatApi
    private var response: MockHandler = { status(404) }

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> response(this, request) })
        api = WebchatApi(client)
    }

    private fun ok(body: String) {
        response = { jsonResponse(body) }
    }

    private fun target(): String {
        val request = capturedRequests(client).last()
        val query = request.url.encodedQuery
        return request.url.encodedPath + if (query.isEmpty()) "" else "?$query"
    }

    @Test
    fun `contacts listing keeps its trailing slash`() = runTest {
        ok("""{"response":{"content":[],"number":0,"size":50,"totalElements":0,"totalPages":0}}""")
        api.contacts(page = 0, size = 50)
        assertEquals("/control/manage/webchat/contacts/?page=0&size=50", target())
    }

    /**
     * Без `connectorCode` сюда попадают все переписки пользователя, а не только чаты, — фильтр
     * такая же часть маршрута, как слэш.
     */
    @Test
    fun `sessions listing filters by connector and keeps its trailing slash`() = runTest {
        ok("""{"response":{"content":[],"number":0,"size":50,"totalElements":0,"totalPages":0}}""")
        api.sessions(agentId = "a-1", connectorCode = "webchat", page = 0, size = 50)
        assertEquals(
            "/control/manage/sessions/?agentId=a-1&connectorCode=webchat&page=0&size=50",
            target(),
        )
    }

    /** Переименование — PATCH по самой сессии; тело ровно `{"title": …}`. */
    @Test
    fun `renaming patches the session itself`() = runTest {
        ok("""{"response":{"id":"s-1","title":"Отпуск в июле"}}""")
        api.renameSession("s-1", RenameSessionRequest("Отпуск в июле"))
        val request = capturedRequests(client).single()
        assertEquals("/control/manage/sessions/s-1", target())
        assertEquals("PATCH", request.method.value)
        assertEquals("""{"title":"Отпуск в июле"}""", request.bodyText())
    }

    @Test
    fun `one session has no trailing slash`() = runTest {
        ok("""{"response":{"id":"s-1"}}""")
        api.session("s-1")
        assertEquals("/control/manage/sessions/s-1", target())
    }

    @Test
    fun `starting a session has no trailing slash`() = runTest {
        ok("""{"response":{"id":"s-1"}}""")
        api.startSession(StartSessionRequest("a-1"))
        val request = capturedRequests(client).single()
        assertEquals("/control/manage/webchat/sessions", target())
        assertEquals("POST", request.method.value)
    }

    @Test
    fun `messages history keeps its trailing slash`() = runTest {
        ok("""{"response":{"content":[],"number":0,"size":50,"totalElements":0,"totalPages":0}}""")
        api.messages(sessionId = "s-1", page = 1, size = 50)
        assertEquals("/control/manage/sessions/s-1/messages/?page=1&size=50", target())
    }

    @Test
    fun `sending a message has no trailing slash`() = runTest {
        ok("""{"response":{"sessionId":"s-1","messageId":"m-1"}}""")
        api.sendMessage("s-1", SendMessageRequest(text = "привет"))
        assertEquals("/control/manage/webchat/sessions/s-1/messages", target())
    }

    @Test
    fun `read pointer goes to the read endpoint`() = runTest {
        ok("""{"response":null}""")
        api.markRead("s-1", MarkReadRequest("10000000-0000-7000-8000-000000000005"))
        val request = capturedRequests(client).single()
        assertEquals("/control/manage/sessions/s-1/read", target())
        // Передаётся id строки, а не messageId — иначе 400.
        assertEquals(
            """{"lastReadMessageId":"10000000-0000-7000-8000-000000000005"}""",
            request.bodyText(),
        )
    }

    @Test
    fun `empty read body marks the whole session read`() = runTest {
        ok("""{"response":null}""")
        api.markRead("s-1", MarkReadRequest(null))
        assertEquals("{}", capturedRequests(client).single().bodyText())
    }

    @Test
    fun `cancel goes by session — not by run`() = runTest {
        ok("""{"response":{"sessionId":"s-1","cancelled":2}}""")
        api.cancelSession("s-1")
        assertEquals("/control/manage/runs/sessions/s-1/cancel", target())
    }

    @Test
    fun `user channel token endpoint`() = runTest {
        ok("""{"response":{"connectionToken":"c","subscriptionToken":"s","channel":"user:1","wsUrl":"ws://x/connection/websocket"}}""")
        api.userToken()
        assertEquals("/control/manage/centrifugo/token", target())
    }

    /** Закрытие — действие над сессией, а не удаление: `POST .../close`, а не `DELETE`. */
    @Test
    fun `closing a session posts to the close action`() = runTest {
        ok("""{"response":{"id":"s-1"}}""")
        api.closeSession("s-1")
        val request = capturedRequests(client).single()
        assertEquals("/control/manage/sessions/s-1/close", target())
        assertEquals("POST", request.method.value)
    }
}
