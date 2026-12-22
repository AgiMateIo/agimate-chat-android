package ru.agimate.mobile.data.views

import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.ui.text.uiText
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Один загрузчик на две поверхности: карточка грузит вызов и страницу параллельно (дескриптор уже
 * есть), полный экран — последовательно (в маршруте только id). Классификация `404/403/502` одна:
 * от неё зависит, карточка останется, снимется или покажет ошибку с повтором.
 */
class ToolCallViewLoaderTest {

    private lateinit var client: HttpClient
    private lateinit var loader: ToolCallViewLoader

    private var callStatus = 200
    private var callBody = READY_CALL
    private var contentStatus = 200
    private var contentBody = CONTENT

    private val descriptor = ToolCallDescriptor(
        toolCallId = "c2",
        name = "show_memory",
        connectionId = "k1",
        viewUri = "ui://v",
    )

    @BeforeTest
    fun setUp() {
        client = mockClient({ request ->
            val path = request.url.encodedPath
            when {
                path.contains("/tool-calls/") ->
                    jsonResponse(callBody, HttpStatusCode.fromValue(callStatus))
                path.endsWith("/views/content") ->
                    jsonResponse(contentBody, HttpStatusCode.fromValue(contentStatus))
                else -> jsonResponse("", HttpStatusCode.NotFound)
            }
        })
        loader = ToolCallViewLoader(ViewsRepository(ViewsApi(client)))
    }

    @Test
    fun `descriptor load requests the call and the page`() = runTest {
        val result = loader.load("a1", "s1", descriptor)

        assertTrue(result is ToolCallView.Ready, "expected Ready, got $result")
        result as ToolCallView.Ready
        assertEquals("show_memory", result.call.name)
        assertEquals("<html>view</html>", result.content.html)

        val paths = requests().map { it.url.encodedPath }
        assertEquals(2, paths.size)
        assertTrue(paths.any { it == "/control/manage/sessions/s1/tool-calls/c2" })
        assertTrue(paths.any { it == "/control/manage/agents/a1/views/content" })
    }

    @Test
    fun `call 404 and 403 are NoView`() = runTest {
        callStatus = 404
        assertEquals(ToolCallView.NoView, loader.load("a1", "s1", descriptor))

        callStatus = 403
        assertEquals(ToolCallView.NoView, loader.load("a1", "s1", descriptor))
    }

    @Test
    fun `a call without a view is NoView`() = runTest {
        callBody = """{"response":{"toolCallId":"c2","name":"get_memory","connectionId":"k1"}}"""

        assertEquals(ToolCallView.NoView, loader.load("a1", "s1", descriptor))
    }

    @Test
    fun `page 404 is PageGone and page 403 is NoView`() = runTest {
        contentStatus = 404
        assertEquals(ToolCallView.PageGone, loader.load("a1", "s1", descriptor))

        contentStatus = 403
        assertEquals(ToolCallView.NoView, loader.load("a1", "s1", descriptor))
    }

    @Test
    fun `page 502 is PageFailed with the server text`() = runTest {
        contentStatus = 502
        contentBody = """{"error":{"message":"server did not answer"}}"""

        val result = loader.load("a1", "s1", descriptor)

        result as ToolCallView.PageFailed
        assertEquals(uiText("server did not answer"), result.message)
    }

    @Test
    fun `call 502 is CallFailed with the server text`() = runTest {
        callStatus = 502
        callBody = """{"error":{"message":"journal is down"}}"""

        val result = loader.load("a1", "s1", descriptor)

        result as ToolCallView.CallFailed
        assertEquals(uiText("journal is down"), result.message)
    }

    @Test
    fun `a running call keeps a null result`() = runTest {
        callBody = """{"response":{"toolCallId":"c2","name":"show_memory","connectionId":"k1",
            "viewUri":"ui://v","input":{}}}"""

        val result = loader.load("a1", "s1", descriptor) as ToolCallView.Ready

        assertNull(result.call.result)
    }

    @Test
    fun `the sequential overload fetches the call before the page`() = runTest {
        val result = loader.load("a1", "s1", "c2")

        assertTrue(result is ToolCallView.Ready, "expected Ready, got $result")
        val paths = requests().map { it.url.encodedPath }
        assertEquals(
            listOf(
                "/control/manage/sessions/s1/tool-calls/c2",
                "/control/manage/agents/a1/views/content",
            ),
            paths,
        )
    }

    @Test
    fun `refresh maps 404 to Gone — success to Updated and a server error to Failed`() = runTest {
        callStatus = 404
        assertEquals(ToolCallRefresh.Gone, loader.refreshCall("s1", "c2"))

        callStatus = 200
        val updated = loader.refreshCall("s1", "c2")
        assertTrue(updated is ToolCallRefresh.Updated, "expected Updated, got $updated")

        callStatus = 500
        assertEquals(ToolCallRefresh.Failed, loader.refreshCall("s1", "c2"))
    }

    private fun requests() = capturedRequests(client)

    private companion object {
        const val READY_CALL =
            """{"response":{"toolCallId":"c2","name":"show_memory","connectionId":"k1",
                "viewUri":"ui://v","input":{"q":"all"},
                "result":{"content":[{"type":"text","text":"ok"}],"isError":false}}}"""
        const val CONTENT =
            """{"response":{"uri":"ui://v","mimeType":"text/html","html":"<html>view</html>"}}"""
    }
}
