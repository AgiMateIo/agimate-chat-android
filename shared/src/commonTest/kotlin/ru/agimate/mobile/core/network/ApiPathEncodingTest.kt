package ru.agimate.mobile.core.network

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import ru.agimate.mobile.core.auth.AuthMethodsApi
import ru.agimate.mobile.data.agents.AgentsApi
import ru.agimate.mobile.data.agents.BindConnectorRequest
import ru.agimate.mobile.data.agents.HideStarterRequest
import ru.agimate.mobile.data.agents.RenameAgentRequest
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.user.UserApi
import ru.agimate.mobile.data.views.ViewToolCallRequest
import ru.agimate.mobile.data.views.ViewsApi
import ru.agimate.mobile.data.webchat.MarkReadRequest
import ru.agimate.mobile.data.webchat.RenameSessionRequest
import ru.agimate.mobile.data.webchat.SendMessageRequest
import ru.agimate.mobile.data.webchat.WebchatApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Динамический идентификатор из ответа сервера (sessionId, agentId, fileId, provider) обязан
 * оставаться одним сегментом пути: `/`, `?`, `#`, пробел и `%` кодируются так же, как это делал
 * Retrofit `@Path`. Иначе идентификатор дробин маршрут или добавляет query/fragment.
 */
class ApiPathEncodingTest {

    private val nasty = "a/b?c#d e%f"
    private val encoded = "a%2Fb%3Fc%23d%20e%25f"

    private suspend fun requestsOf(calls: suspend (HttpClient) -> Unit): List<HttpRequestData> {
        val client = mockClient({ jsonResponse("""{"response":null}""") })
        calls(client)
        return capturedRequests(client)
    }

    private fun assertSingleSegments(requests: List<HttpRequestData>, expectedPaths: List<String>) {
        assertEquals(expectedPaths, requests.map { it.url.encodedPath })
        requests.forEach { request ->
            assertTrue(request.url.fragment.isEmpty(), "fragment must stay empty: ${request.url}")
        }
    }

    @Test
    fun `webchat session ids stay one path segment in every route`() = runTest {
        val requests = requestsOf { client ->
            val api = WebchatApi(client)
            api.session(nasty)
            api.renameSession(nasty, RenameSessionRequest("t"))
            api.closeSession(nasty)
            api.messages(nasty, page = 0, size = 10)
            api.sendMessage(nasty, SendMessageRequest(text = "x"))
            api.markRead(nasty, MarkReadRequest(null))
            api.cancelSession(nasty)
        }

        assertSingleSegments(
            requests,
            listOf(
                "/control/manage/sessions/$encoded",
                "/control/manage/sessions/$encoded",
                "/control/manage/sessions/$encoded/close",
                "/control/manage/sessions/$encoded/messages/",
                "/control/manage/webchat/sessions/$encoded/messages",
                "/control/manage/sessions/$encoded/read",
                "/control/manage/runs/sessions/$encoded/cancel",
            ),
        )
    }

    @Test
    fun `agent ids stay one path segment in agents and views routes`() = runTest {
        val requests = requestsOf { client ->
            val agents = AgentsApi(client)
            agents.bindConnector(nasty, BindConnectorRequest("x"))
            agents.agent(nasty)
            agents.patchAgent(nasty, RenameAgentRequest("x"))
            agents.starters(nasty)
            agents.hideStarter(nasty, HideStarterRequest("s1", "t"))
            val views = ViewsApi(client)
            views.views(nasty)
            views.content(nasty, "c1", "ui://v")
            views.callTool(nasty, ViewToolCallRequest("c1", "tool", buildJsonObject { }))
            views.toolCall(nasty, nasty)
        }

        assertSingleSegments(
            requests,
            listOf(
                "/control/manage/agents/$encoded/connections/",
                "/control/manage/agents/$encoded",
                "/control/manage/agents/$encoded",
                "/control/manage/agents/$encoded/starters/",
                "/control/manage/agents/$encoded/starters/hidden",
                "/control/manage/agents/$encoded/views/",
                "/control/manage/agents/$encoded/views/content",
                "/control/manage/agents/$encoded/views/tools/call",
                "/control/manage/sessions/$encoded/tool-calls/$encoded",
            ),
        )
    }

    @Test
    fun `file user and provider ids stay one path segment`() = runTest {
        val requests = requestsOf { client ->
            FilesApi(client).deleteFile(nasty)
            UserApi(client).revokeSession(nasty)
            AuthMethodsApi(client).unlinkProvider(nasty)
        }

        assertSingleSegments(
            requests,
            listOf(
                "/control/manage/files/$encoded",
                "/user/sessions/$encoded",
                "/user/auth/methods/oauth/$encoded",
            ),
        )
    }
}
