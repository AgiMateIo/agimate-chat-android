package ru.agimate.mobile.feature.chat

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.realtime.RealtimeEvent
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import ru.agimate.mobile.data.webchat.WebchatSessionDto
import kotlin.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Список переписок агента: страницы, живые строки и локальные правки поверх снимка сервера.
 *
 * Обещания, ради которых контроллер вынесен из ViewModel: ответ страницы — снимок, снятый
 * раньше живых событий и локальных переименований/закрытий, поэтому поверх него всегда
 * накладывается оверлей; созданная строка не теряется, даже если страница её ещё не знает;
 * чужие строки (другой агент, другой коннектор, субагент) не попадают в список.
 *
 * Ответы, которые надо удержать, приходят только с потоков OkHttp: `advanceUntilIdle` их не
 * дождётся. Поэтому запрос держится защёлкой в диспетчере, а тест ждёт `StateFlow`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatSessionsControllerTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: WebchatRepository

    private var handler: (RecordedRequest) -> MockResponse = { MockResponse(code = 404) }
    private val releases = mutableListOf<CompletableDeferred<Unit>>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
        }
        server.start()
        val retrofit = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
            .build()
        repository = WebchatRepository(retrofit.create(WebchatApi::class.java))
    }

    @After
    fun tearDown() {
        releases.forEach { it.complete(Unit) }
        server.close()
    }

    private fun ok(body: String) = MockResponse(code = 200, body = body)

    private fun requests(): List<RecordedRequest> =
        generateSequence { server.takeRequest(100, TimeUnit.MILLISECONDS) }.toList()

    /** Удержать следующий ответ в диспетчере до [release]. */
    private fun hold(): Pair<CompletableDeferred<Unit>, CompletableDeferred<Unit>> {
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        releases += release
        handler = {
            arrived.complete(Unit)
            runBlocking { release.await() }
            ok(PAGE_ONE)
        }
        return arrived to release
    }

    private fun pages(vararg bodies: String) {
        var index = 0
        handler = {
            ok(bodies[index++])
        }
    }

    @Test
    fun `load first page populates sessions and marks loaded`() = runTest {
        pages(PAGE_ONE)
        val controller = ChatSessionsController(AGENT, repository, this)

        controller.load()

        val state = controller.state.first { it.loaded }
        assertFalse(state.loading)
        assertTrue(state.loaded)
        assertFalse(state.loadingMore)
        assertFalse(state.endReached)
        assertNull(state.error)
        assertEquals(listOf("s1", "s2"), state.sessions.map { it.sessionId })
        assertEquals(listOf("First", "Second"), state.sessions.map { it.title })

        val request = requests().single()
        assertEquals(AGENT, request.url.queryParameter("agentId"))
        assertEquals(WebchatRepository.CONNECTOR_WEBCHAT, request.url.queryParameter("connectorCode"))
        assertEquals("0", request.url.queryParameter("page"))
        assertEquals(WebchatRepository.PAGE_SIZE.toString(), request.url.queryParameter("size"))
    }

    @Test
    fun `loadMore appends the next page without duplicate ids`() = runTest {
        pages(PAGE_ONE, PAGE_TWO_WITH_OVERLAP)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.loadMore()

        val state = controller.state.first { it.sessions.size == 3 }
        assertEquals(listOf("s1", "s2", "s3"), state.sessions.map { it.sessionId })
        assertFalse(state.loadingMore)
        assertTrue(state.endReached)
        assertNull(state.error)

        val second = requests().first { it.url.queryParameter("page") == "1" }
        assertEquals(AGENT, second.url.queryParameter("agentId"))
        assertEquals(WebchatRepository.CONNECTOR_WEBCHAT, second.url.queryParameter("connectorCode"))
    }

    @Test
    fun `loadMore error keeps rows and retries the same page`() = runTest {
        var moreRequests = 0
        handler = { request ->
            when (request.url.queryParameter("page")) {
                "0" -> ok(PAGE_ONE)
                "1" -> if (moreRequests++ == 0) {
                    MockResponse(code = 500)
                } else {
                    ok(PAGE_TWO_WITH_OVERLAP)
                }
                else -> MockResponse(code = 404)
            }
        }
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.loadMore()
        val failed = controller.state.first { it.error != null }
        assertEquals(listOf("s1", "s2"), failed.sessions.map { it.sessionId })
        assertTrue(failed.loadMoreFailed)
        assertFalse(failed.loadingMore)

        controller.loadMore()
        val state = controller.state.first { it.endReached }
        assertNull(state.error)
        assertFalse(state.loadMoreFailed)
        assertEquals(listOf("s1", "s2", "s3"), state.sessions.map { it.sessionId })
    }

    @Test
    fun `live row during load wins over the page snapshot`() = runTest {
        val (arrived, release) = hold()
        val controller = ChatSessionsController(AGENT, repository, this)

        controller.load()
        arrived.await()
        controller.onEvent(
            event(
                row("s1", title = "Live", activity = T11, isRunning = true),
                created = false,
            ),
        )
        release.complete(Unit)

        val state = controller.state.first { it.loaded }
        val row = state.sessions.single { it.sessionId == "s1" }
        assertEquals("Live", row.title)
        assertTrue(row.isRunning)
    }

    @Test
    fun `created row survives the first page response and is sorted by activity`() = runTest {
        val (arrived, release) = hold()
        val controller = ChatSessionsController(AGENT, repository, this)

        controller.load()
        arrived.await()
        controller.apply(session(row("s0", title = "New", activity = T11)), created = true)
        release.complete(Unit)

        val state = controller.state.first { it.loaded }
        assertEquals(listOf("s0", "s1", "s2"), state.sessions.map { it.sessionId })
        assertEquals("New", state.sessions.first().title)
    }

    @Test
    fun `rename and close overlay survive a stale reload`() = runTest {
        pages(PAGE_ONE, PAGE_RELOAD)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.apply(session(row("s1", title = "Renamed", activity = T10)))
        controller.apply(session(row("s2", title = "Second", activity = T9, closedAt = T9)))

        val applied = controller.state.value
        assertEquals("Renamed", applied.sessions.single { it.sessionId == "s1" }.title)
        assertTrue(applied.sessions.single { it.sessionId == "s2" }.isClosed)

        controller.onResync()

        // s3 есть только в свежем ответе — по нему видно, что перечитывание доехало.
        val state = controller.state.first { st -> st.sessions.any { it.sessionId == "s3" } }
        assertEquals("Renamed", state.sessions.single { it.sessionId == "s1" }.title)
        val closed = state.sessions.single { it.sessionId == "s2" }
        assertEquals(T9, closed.closedAt)
        assertEquals("Third", state.sessions.single { it.sessionId == "s3" }.title)
        assertEquals(
            listOf("0", "0"),
            requests().map { it.url.queryParameter("page") },
        )
    }

    @Test
    fun `foreign rows are ignored on pages and in live events`() = runTest {
        pages(PAGE_WITH_FOREIGN)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()

        val loaded = controller.state.first { it.loaded }
        assertEquals(listOf("s1"), loaded.sessions.map { it.sessionId })

        controller.onEvent(event(row("other-agent", agentId = "a2", activity = T11)))
        controller.onEvent(event(row("telegram", connectorCode = "telegram", activity = T11)))
        controller.onEvent(event(row("subagent", parentSessionId = "s1", activity = T11)))

        assertEquals(listOf("s1"), controller.state.value.sessions.map { it.sessionId })
    }

    @Test
    fun `first page error keeps sessions empty and retry clears it`() = runTest {
        var fail = true
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        releases += release
        handler = {
            if (fail) {
                MockResponse(code = 500)
            } else {
                arrived.complete(Unit)
                runBlocking { release.await() }
                ok(PAGE_ONE)
            }
        }
        val controller = ChatSessionsController(AGENT, repository, this)

        controller.load()

        val failed = controller.state.first { it.error != null }
        assertFalse(failed.loading)
        assertFalse(failed.loaded)
        assertTrue(failed.sessions.isEmpty())
        assertNotNull(failed.error)

        fail = false
        controller.load()
        arrived.await()
        val retrying = controller.state.value
        assertNull("повтор должен снять прежнюю ошибку", retrying.error)
        assertTrue("на пустом списке повтор показывает загрузку", retrying.loading)
        assertFalse(retrying.loaded)

        release.complete(Unit)

        val state = controller.state.first { it.loaded }
        assertNull(state.error)
        assertFalse(state.loading)
        assertEquals(listOf("s1", "s2"), state.sessions.map { it.sessionId })
    }

    @Test
    fun `created live row inserts even when older than the loaded pages`() = runTest {
        pages(PAGE_ONE)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.onEvent(event(row("old", activity = T0), created = true))

        assertEquals(listOf("s1", "s2", "old"), controller.state.value.sessions.map { it.sessionId })
    }

    @Test
    fun `stale updated live row from an unloaded page is not inserted`() = runTest {
        pages(PAGE_ONE)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.onEvent(event(row("old", activity = T0), created = false))

        assertEquals(listOf("s1", "s2"), controller.state.value.sessions.map { it.sessionId })
    }

    @Test
    fun `local rename wins over a stale loadMore page`() = runTest {
        pages(PAGE_ONE, PAGE_TWO_WITH_OVERLAP)
        val controller = ChatSessionsController(AGENT, repository, this)
        controller.load()
        controller.state.first { it.loaded }

        controller.apply(session(row("s2", title = "Renamed", activity = T9)))
        controller.loadMore()

        val state = controller.state.first { it.endReached }
        assertEquals(listOf("s1", "s2", "s3"), state.sessions.map { it.sessionId })
        assertEquals("Renamed", state.sessions.single { it.sessionId == "s2" }.title)
        assertEquals("Third", state.sessions.single { it.sessionId == "s3" }.title)
    }

    private data class Row(
        val id: String,
        val agentId: String = AGENT,
        val connectorCode: String = WebchatRepository.CONNECTOR_WEBCHAT,
        val parentSessionId: String? = null,
        val title: String = "",
        val activity: Instant = T10,
        val closedAt: Instant? = null,
        val isRunning: Boolean = false,
    )

    private fun row(
        id: String,
        agentId: String = AGENT,
        connectorCode: String = WebchatRepository.CONNECTOR_WEBCHAT,
        parentSessionId: String? = null,
        title: String = id,
        activity: Instant = T10,
        closedAt: Instant? = null,
        isRunning: Boolean = false,
    ) = Row(
        id = id,
        agentId = agentId,
        connectorCode = connectorCode,
        parentSessionId = parentSessionId,
        title = title,
        activity = activity,
        closedAt = closedAt,
        isRunning = isRunning,
    )

    private fun event(row: Row, created: Boolean = false) = RealtimeEvent.Session(
        created = created,
        row = WebchatSessionDto(
            id = row.id,
            agentId = row.agentId,
            connectorCode = row.connectorCode,
            parentSessionId = row.parentSessionId,
            title = row.title,
            lastActivityAt = row.activity,
            closedAt = row.closedAt,
            unreadCount = 0,
            isRunning = row.isRunning,
        ),
    )

    private fun session(row: Row) = ChatSession(
        sessionId = row.id,
        agentId = row.agentId,
        connectorCode = row.connectorCode,
        parentSessionId = row.parentSessionId,
        title = row.title,
        lastActivityAt = row.activity,
        closedAt = row.closedAt,
        createdAt = row.activity,
        unreadCount = 0,
        preview = null,
        isRunning = row.isRunning,
    )

    private companion object {
        const val AGENT = "a1"

        val T0: Instant = Instant.parse("2026-01-01T08:00:00Z")
        val T9: Instant = Instant.parse("2026-01-01T09:00:00Z")
        val T10: Instant = Instant.parse("2026-01-01T10:00:00Z")
        val T11: Instant = Instant.parse("2026-01-01T11:00:00Z")

        val PAGE_ONE = """
            {"response":{"content":[
                {"id":"s1","agentId":"a1","connectorCode":"webchat","title":"First",
                 "lastActivityAt":"2026-01-01T10:00:00Z"},
                {"id":"s2","agentId":"a1","connectorCode":"webchat","title":"Second",
                 "lastActivityAt":"2026-01-01T09:00:00Z"}],
             "number":0,"size":50,"totalElements":150,"totalPages":3}}
        """

        val PAGE_TWO_WITH_OVERLAP = """
            {"response":{"content":[
                {"id":"s2","agentId":"a1","connectorCode":"webchat","title":"Second",
                 "lastActivityAt":"2026-01-01T09:00:00Z"},
                {"id":"s3","agentId":"a1","connectorCode":"webchat","title":"Third",
                 "lastActivityAt":"2026-01-01T08:00:00Z"}],
             "number":1,"size":50,"totalElements":100,"totalPages":2}}
        """

        val PAGE_RELOAD = """
            {"response":{"content":[
                {"id":"s1","agentId":"a1","connectorCode":"webchat","title":"First",
                 "lastActivityAt":"2026-01-01T10:00:00Z"},
                {"id":"s2","agentId":"a1","connectorCode":"webchat","title":"Second",
                 "lastActivityAt":"2026-01-01T09:00:00Z"},
                {"id":"s3","agentId":"a1","connectorCode":"webchat","title":"Third",
                 "lastActivityAt":"2026-01-01T08:00:00Z"}],
             "number":0,"size":50,"totalElements":150,"totalPages":3}}
        """

        val PAGE_WITH_FOREIGN = """
            {"response":{"content":[
                {"id":"s1","agentId":"a1","connectorCode":"webchat","title":"First",
                 "lastActivityAt":"2026-01-01T10:00:00Z"},
                {"id":"other-agent","agentId":"a2","connectorCode":"webchat","title":"Alien",
                 "lastActivityAt":"2026-01-01T11:00:00Z"},
                {"id":"telegram","agentId":"a1","connectorCode":"telegram","title":"Telegram",
                 "lastActivityAt":"2026-01-01T11:00:00Z"},
                {"id":"subagent","agentId":"a1","connectorCode":"webchat",
                 "parentSessionId":"s1","title":"Sub","lastActivityAt":"2026-01-01T11:00:00Z"}],
             "number":0,"size":50,"totalElements":200,"totalPages":2}}
        """
    }
}
