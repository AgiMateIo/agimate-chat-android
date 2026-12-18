package ru.agimate.mobile.feature.chat

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.data.drafts.DraftGate
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Отправка сообщения и ленивое создание сессии.
 *
 * Ответы приходят только с потоков OkHttp: `advanceUntilIdle` их не дождётся, поэтому тело теста
 * само ждёт `send`, а порядок «черновик/сессия/запрос» фиксируется в диспетчере защёлками и общим
 * журналом событий.
 */
class ChatMessageSenderTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: WebchatRepository
    private lateinit var drafts: RecordingDraftGate
    private lateinit var sender: ChatMessageSender

    private var handler: (RecordedRequest) -> MockResponse = { MockResponse(code = 404) }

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
        drafts = RecordingDraftGate()
        sender = ChatMessageSender(repository, drafts)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `existing session with null agentId sends to that id and clears composer draft first`() = runTest {
        var clearedBeforeRequest = false
        handler = route(
            send = {
                clearedBeforeRequest = "clear:$SESSION_KEY" in drafts.events
                ok("""{"response":{"sessionId":"$EXISTING","messageId":"m1"}}""")
            },
        )
        var created: ChatSession? = null

        val outcome = sender.send(
            activeSessionId = EXISTING,
            agentId = null,
            draftKey = SESSION_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = true,
            onSessionCreated = { created = it },
        )

        assertEquals(SendOutcome.Sent(session = null, messageId = "m1"), outcome)
        assertNull(created)
        assertTrue("черновик очищается до запроса", clearedBeforeRequest)
        assertEquals(listOf("clear:$SESSION_KEY"), drafts.events.toList())
        val request = requests().single()
        assertEquals("/control/manage/webchat/sessions/$EXISTING/messages", request.url.encodedPath)
        assertEquals("""{"text":"hello"}""", request.body?.utf8())
    }

    @Test
    fun `existing session starter neither clears nor moves the draft`() = runTest {
        handler = route()

        val outcome = sender.send(
            activeSessionId = EXISTING,
            agentId = null,
            draftKey = SESSION_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = false,
            onSessionCreated = { },
        )

        assertEquals(SendOutcome.Sent(session = null, messageId = "m1"), outcome)
        assertTrue(drafts.events.isEmpty())
        assertEquals(
            listOf("/control/manage/webchat/sessions/$EXISTING/messages"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun `draft composer clears, creates a session and sends to the new id`() = runTest {
        val created = CompletableDeferred<ChatSession>()
        var clearedBeforeCreate = false
        var createdBeforeSend = false
        handler = route(
            create = {
                clearedBeforeCreate = "clear:$NEW_DRAFT_KEY" in drafts.events
                ok("""{"response":{"id":"$CREATED_ID","agentId":"$AGENT"}}""")
            },
            send = {
                createdBeforeSend = created.isCompleted
                ok("""{"response":{"sessionId":"$CREATED_ID","messageId":"m2"}}""")
            },
        )

        val outcome = sender.send(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = NEW_DRAFT_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = true,
            onSessionCreated = { created.complete(it) },
        )

        val session = created.await()
        assertEquals(CREATED_ID, session.sessionId)
        assertEquals(AGENT, session.agentId)
        assertEquals(SendOutcome.Sent(session = session, messageId = "m2"), outcome)
        assertTrue("черновик очищается до создания сессии", clearedBeforeCreate)
        assertTrue("onSessionCreated до отправки сообщения", createdBeforeSend)
        assertFalse("композер не переносит черновик", drafts.events.any { it.startsWith("move:") })
        assertEquals(listOf("clear:$NEW_DRAFT_KEY"), drafts.events.toList())
        assertEquals(
            listOf(CREATE_PATH, "/control/manage/webchat/sessions/$CREATED_ID/messages"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun `starter with a composer draft moves it to the created session before onSessionCreated`() = runTest {
        val created = CompletableDeferred<ChatSession>()
        var eventsAtCallback: List<String>? = null
        handler = route(
            send = { ok("""{"response":{"sessionId":"$CREATED_ID","messageId":"m3"}}""") },
        )

        val outcome = sender.send(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = NEW_DRAFT_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = false,
            onSessionCreated = {
                eventsAtCallback = drafts.events.toList()
                created.complete(it)
            },
        )

        val session = created.await()
        assertEquals(SendOutcome.Sent(session = session, messageId = "m3"), outcome)
        assertFalse("подсказка не очищает композер", drafts.events.any { it.startsWith("clear:") })
        val moved = listOf("move:$NEW_DRAFT_KEY->$CREATED_ID")
        assertEquals(moved, drafts.events.toList())
        assertEquals("перенос до onSessionCreated", moved, eventsAtCallback)
        assertEquals(
            listOf(CREATE_PATH, "/control/manage/webchat/sessions/$CREATED_ID/messages"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun `failure creating a session fails with the draft key and never sends`() = runTest {
        handler = route(create = { MockResponse(code = 500) })
        var created: ChatSession? = null

        val outcome = sender.send(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = NEW_DRAFT_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = true,
            onSessionCreated = { created = it },
        )

        assertNull(created)
        val failed = outcome as SendOutcome.Failed
        assertNull(failed.session)
        assertEquals(NEW_DRAFT_KEY, failed.finalKey)
        assertTrue(failed.error is ApiException.Server)
        assertEquals(500, (failed.error as ApiException.Server).code)
        assertEquals(listOf(CREATE_PATH), requests().map { it.url.encodedPath })
        assertEquals(listOf("clear:$NEW_DRAFT_KEY"), drafts.events.toList())
    }

    @Test
    fun `failure sending after creation reports the created session and its id`() = runTest {
        handler = route(send = { MockResponse(code = 400) })
        var created: ChatSession? = null

        val outcome = sender.send(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = NEW_DRAFT_KEY,
            text = "hello",
            attachments = emptyList(),
            fromComposer = true,
            onSessionCreated = { created = it },
        )

        assertEquals(CREATED_ID, created?.sessionId)
        val failed = outcome as SendOutcome.Failed
        assertEquals(CREATED_ID, failed.session?.sessionId)
        assertEquals(CREATED_ID, failed.finalKey)
        assertTrue(failed.error is ApiException.BadRequest)
        assertEquals(
            listOf(CREATE_PATH, "/control/manage/webchat/sessions/$CREATED_ID/messages"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun `missing agentId with no active session fails before any network call`() {
        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                sender.send(
                    activeSessionId = null,
                    agentId = null,
                    draftKey = NEW_DRAFT_KEY,
                    text = "hello",
                    attachments = emptyList(),
                    fromComposer = true,
                    onSessionCreated = { },
                )
            }
        }

        assertTrue(error is IllegalStateException)
        assertEquals(0, server.requestCount)
        assertTrue("ошибка вызова не стирает черновик", drafts.events.isEmpty())
    }

    @Test
    fun `attachments are sent as file-id parts and blank text is omitted`() = runTest {
        handler = route()
        val outcome = sender.send(
            activeSessionId = EXISTING,
            agentId = AGENT,
            draftKey = SESSION_KEY,
            text = "   ",
            attachments = listOf(
                pending("l1", fileId = "f1"),
                pending("l2", fileId = null),
                pending("l3", fileId = "f2"),
            ),
            fromComposer = true,
            onSessionCreated = { },
        )

        assertTrue(outcome is SendOutcome.Sent)
        val body = requests().single().body?.utf8()
        assertEquals("""{"parts":[{"fileId":"f1"},{"fileId":"f2"}]}""", body)
    }

    private fun ok(body: String) = MockResponse(code = 200, body = body)

    private fun route(
        create: () -> MockResponse = {
            ok("""{"response":{"id":"$CREATED_ID","agentId":"$AGENT"}}""")
        },
        send: () -> MockResponse = {
            ok("""{"response":{"sessionId":"$EXISTING","messageId":"m1"}}""")
        },
    ): (RecordedRequest) -> MockResponse = { request ->
        when {
            request.method == "POST" && request.url.encodedPath == CREATE_PATH -> create()
            request.method == "POST" && request.url.encodedPath.endsWith("/messages") -> send()
            else -> MockResponse(code = 404)
        }
    }

    private fun requests(): List<RecordedRequest> =
        generateSequence { server.takeRequest(100, TimeUnit.MILLISECONDS) }.toList()

    private fun pending(localId: String, fileId: String?) = PendingAttachment(
        localId = localId,
        name = "$localId.png",
        mime = "image/png",
        sizeBytes = 10,
        uri = null,
        fileId = fileId,
        uploading = fileId == null,
    )

    private class RecordingDraftGate : DraftGate {
        val events = CopyOnWriteArrayList<String>()

        override fun clear(key: String) {
            events += "clear:$key"
        }

        override fun move(from: String, to: String) {
            events += "move:$from->$to"
        }

        override fun restore(
            key: String,
            agentId: String?,
            text: String,
            attachments: List<PendingAttachment>,
        ) {
            events += "restore:$key"
        }
    }

    private companion object {
        const val AGENT = "a1"
        const val EXISTING = "s1"
        const val CREATED_ID = "s-new"
        const val SESSION_KEY = "s1"
        const val NEW_DRAFT_KEY = "draft:a1"
        const val CREATE_PATH = "/control/manage/webchat/sessions"
    }
}
