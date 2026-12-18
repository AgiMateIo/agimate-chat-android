package ru.agimate.mobile.feature.chat

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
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
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.data.drafts.DraftGate
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Сквозная транзакция отправки: подготовка оптимистичного сообщения, ленивое создание сессии,
 * доставка и возврат черновика под финальным ключом.
 *
 * Цепочка настоящая — MockWebServer, [WebchatRepository], [ChatMessageSender] — фейковым остаётся
 * только [DraftGate], чтобы проверять записи в хранилище без Keystore и Android.
 */
class ChatSendFlowTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: WebchatRepository
    private lateinit var drafts: FakeDraftGate
    private lateinit var flow: ChatSendFlow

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
        drafts = FakeDraftGate()
        val sender = ChatMessageSender(repository, drafts)
        flow = ChatSendFlow(
            sender = sender,
            drafts = drafts,
            now = { T10 },
            newLocalId = { LOCAL_ID },
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `prepare builds a pending user message and keeps the composer snapshot`() {
        val attachment = pending("l1", fileId = "f1", uploading = false)

        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "  hello  ",
            attachments = listOf(attachment),
            fromComposer = true,
        )

        val message: ChatMessage = prepared.optimistic
        assertNull(message.rowId)
        assertNull(message.messageId)
        assertEquals(MessageDirection.USER, message.direction)
        assertEquals(MessageStream.NONE, message.stream)
        assertEquals("hello", message.text)
        assertEquals(
            listOf(Attachment(fileId = "f1", mime = "image/png", size = 10, name = "l1.png", url = null)),
            message.attachments,
        )
        assertEquals(T10, message.createdAt)
        assertTrue(message.pending)
        assertFalse(message.failed)
        assertEquals(LOCAL_ID, message.localId)
        assertEquals("hello", prepared.text)
        assertEquals(listOf(attachment), prepared.attachments)
        assertEquals(DRAFT_KEY, prepared.draftKey)
        assertEquals(AGENT, prepared.agentId)
        assertTrue(prepared.fromComposer)
        assertTrue("prepare без побочных эффектов", drafts.events.isEmpty())
    }

    @Test
    fun `prepare turns blank input into null text and marks a starter`() {
        val prepared = flow.prepare(
            activeSessionId = EXISTING,
            agentId = null,
            draftKey = EXISTING,
            input = "  \n ",
            attachments = emptyList(),
            fromComposer = false,
        )

        assertNull(prepared.text)
        assertNull(prepared.optimistic.text)
        assertTrue(prepared.optimistic.pending)
        assertFalse(prepared.fromComposer)
        assertNull(prepared.agentId)
        assertTrue(prepared.attachments.isEmpty())
        assertTrue(drafts.events.isEmpty())
    }

    @Test
    fun `composer send from a draft creates a session and keeps the optimistic local id`() = runTest {
        drafts.seed(DRAFT_KEY, Snapshot(AGENT, "hello", emptyList()))
        var clearedBeforeCreate = false
        handler = route(
            create = {
                clearedBeforeCreate = "clear:$DRAFT_KEY" in drafts.events
                ok("""{"response":{"id":"$CREATED_ID","agentId":"$AGENT"}}""")
            },
            send = { ok("""{"response":{"sessionId":"$CREATED_ID","messageId":"m1"}}""") },
        )
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "hello",
            attachments = emptyList(),
            fromComposer = true,
        )
        val created = mutableListOf<ChatSession>()

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { created += it },
            isDelivered = { false },
        )

        val sent = completion.outcome as SendOutcome.Sent
        assertEquals(CREATED_ID, sent.session?.sessionId)
        assertEquals("m1", sent.messageId)
        assertTrue(completion.delivered)
        assertEquals(CREATED_ID, created.single().sessionId)
        assertEquals("тот же localId — тред не сбрасывается", LOCAL_ID, prepared.optimistic.localId)
        assertTrue(clearedBeforeCreate)
        assertEquals(listOf("clear:$DRAFT_KEY"), drafts.events.toList())
        assertNull(drafts.get(DRAFT_KEY))
        assertNull(drafts.get(CREATED_ID))
        assertEquals(
            listOf(CREATE_PATH, "/control/manage/webchat/sessions/$CREATED_ID/messages"),
            requests().map { it.url.encodedPath },
        )
    }

    @Test
    fun `create failure restores the text and attachments under the draft key`() = runTest {
        handler = route(create = { MockResponse(code = 500) })
        val attachment = pending("l1", fileId = "f1", uploading = false)
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "  lost text ",
            attachments = listOf(attachment),
            fromComposer = true,
        )

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { fail("сессия не должна создаваться") },
            isDelivered = { false },
        )

        val failed = completion.outcome as SendOutcome.Failed
        assertNull(failed.session)
        assertEquals(DRAFT_KEY, failed.finalKey)
        assertTrue(failed.error is ApiException.Server)
        assertFalse(completion.delivered)

        flow.restore(prepared, failed.finalKey)

        assertEquals(Snapshot(AGENT, "lost text", listOf(attachment)), drafts.get(DRAFT_KEY))
        assertEquals(
            listOf(RestoreCall(DRAFT_KEY, AGENT, "lost text", listOf(attachment))),
            drafts.restores.toList(),
        )
        assertEquals(listOf("clear:$DRAFT_KEY", "restore:$DRAFT_KEY"), drafts.events.toList())
    }

    @Test
    fun `starter create failure leaves the composer draft untouched and restore is a no-op`() = runTest {
        handler = route(create = { MockResponse(code = 500) })
        val composerAttachment = pending("c1", fileId = "cf1", uploading = false)
        drafts.seed(DRAFT_KEY, Snapshot(AGENT, "composer text", listOf(composerAttachment)))
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "starter text",
            attachments = emptyList(),
            fromComposer = false,
        )

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { fail("сессия не должна создаваться") },
            isDelivered = { false },
        )

        val failed = completion.outcome as SendOutcome.Failed
        assertEquals(DRAFT_KEY, failed.finalKey)
        assertFalse(completion.delivered)

        flow.restore(prepared, failed.finalKey)

        assertEquals(
            Snapshot(AGENT, "composer text", listOf(composerAttachment)),
            drafts.get(DRAFT_KEY),
        )
        assertTrue(drafts.restores.isEmpty())
        assertTrue(drafts.events.isEmpty())
    }

    @Test
    fun `send failure after creation restores under the created session id`() = runTest {
        handler = route(send = { MockResponse(code = 500) })
        val attachment = pending("l1", fileId = "f1", uploading = false)
        var created: ChatSession? = null
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "hello",
            attachments = listOf(attachment),
            fromComposer = true,
        )

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { created = it },
            isDelivered = { false },
        )

        val failed = completion.outcome as SendOutcome.Failed
        assertEquals(CREATED_ID, created?.sessionId)
        assertEquals(CREATED_ID, failed.session?.sessionId)
        assertEquals(CREATED_ID, failed.finalKey)
        assertFalse(completion.delivered)

        flow.restore(prepared, failed.finalKey)

        assertEquals(Snapshot(AGENT, "hello", listOf(attachment)), drafts.get(CREATED_ID))
        assertNull(drafts.get(DRAFT_KEY))
        assertEquals(listOf("clear:$DRAFT_KEY", "restore:$CREATED_ID"), drafts.events.toList())
    }

    @Test
    fun `echo before a failed send counts as delivered so the caller skips restore`() = runTest {
        handler = route(send = { MockResponse(code = 500) })
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "hello",
            attachments = emptyList(),
            fromComposer = true,
        )
        val seenLocalIds = mutableListOf<String>()

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { },
            isDelivered = { localId ->
                seenLocalIds += localId
                true
            },
        )

        assertTrue(completion.outcome is SendOutcome.Failed)
        assertTrue("эхо до ошибки считается доставкой", completion.delivered)
        assertEquals(listOf(LOCAL_ID), seenLocalIds)

        // То же условие, что в VM: восстанавливаем только недоставленную ошибку.
        val failed = completion.outcome as SendOutcome.Failed
        if (!completion.delivered) flow.restore(prepared, failed.finalKey)

        assertTrue("доставленное эхо черновик не возвращает", drafts.restores.isEmpty())
        assertNull(drafts.get(CREATED_ID))
        assertNull(drafts.get(DRAFT_KEY))
    }

    @Test
    fun `starter with a composer draft moves it to the created session and restore stays a no-op`() = runTest {
        val composerAttachment = pending("c1", fileId = "cf1", uploading = false)
        drafts.seed(DRAFT_KEY, Snapshot(AGENT, "composer text", listOf(composerAttachment)))
        handler = route(
            send = { ok("""{"response":{"sessionId":"$CREATED_ID","messageId":"m2"}}""") },
        )
        var created: ChatSession? = null
        val prepared = flow.prepare(
            activeSessionId = null,
            agentId = AGENT,
            draftKey = DRAFT_KEY,
            input = "starter text",
            attachments = emptyList(),
            fromComposer = false,
        )

        val completion = flow.execute(
            prepared = prepared,
            activeSessionId = null,
            onSessionCreated = { created = it },
            isDelivered = { false },
        )

        assertTrue(completion.outcome is SendOutcome.Sent)
        assertTrue(completion.delivered)
        assertEquals(CREATED_ID, created?.sessionId)
        assertEquals(listOf("move:$DRAFT_KEY->$CREATED_ID"), drafts.events.toList())
        assertNull(drafts.get(DRAFT_KEY))
        assertEquals(
            Snapshot(AGENT, "composer text", listOf(composerAttachment)),
            drafts.get(CREATED_ID),
        )

        flow.restore(prepared, CREATED_ID)

        assertTrue(drafts.restores.isEmpty())
        assertEquals(
            Snapshot(AGENT, "composer text", listOf(composerAttachment)),
            drafts.get(CREATED_ID),
        )
    }

    private fun ok(body: String) = MockResponse(code = 200, body = body)

    private fun route(
        create: () -> MockResponse = {
            ok("""{"response":{"id":"$CREATED_ID","agentId":"$AGENT"}}""")
        },
        send: () -> MockResponse = {
            ok("""{"response":{"sessionId":"$CREATED_ID","messageId":"m1"}}""")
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

    private fun pending(
        localId: String,
        fileId: String?,
        uploading: Boolean,
    ) = PendingAttachment(
        localId = localId,
        name = "$localId.png",
        mime = "image/png",
        sizeBytes = 10,
        uri = null,
        fileId = fileId,
        uploading = uploading,
    )

    private data class Snapshot(
        val agentId: String?,
        val text: String,
        val attachments: List<PendingAttachment>,
    )

    private data class RestoreCall(
        val key: String,
        val agentId: String?,
        val text: String,
        val attachments: List<PendingAttachment>,
    )

    private class FakeDraftGate : DraftGate {
        val events = CopyOnWriteArrayList<String>()
        val restores = CopyOnWriteArrayList<RestoreCall>()
        private val entries = ConcurrentHashMap<String, Snapshot>()

        fun seed(key: String, snapshot: Snapshot) {
            entries[key] = snapshot
        }

        fun get(key: String): Snapshot? = entries[key]

        override fun clear(key: String) {
            events += "clear:$key"
            entries.remove(key)
        }

        override fun move(from: String, to: String) {
            events += "move:$from->$to"
            entries.remove(from)?.let { entries[to] = it }
        }

        override fun restore(
            key: String,
            agentId: String?,
            text: String,
            attachments: List<PendingAttachment>,
        ) {
            events += "restore:$key"
            restores += RestoreCall(key, agentId, text, attachments)
            entries[key] = Snapshot(agentId, text, attachments)
        }
    }

    private companion object {
        const val AGENT = "a1"
        const val EXISTING = "s1"
        const val CREATED_ID = "s-new"
        const val DRAFT_KEY = "draft:a1"
        const val LOCAL_ID = "local-1"
        const val CREATE_PATH = "/control/manage/webchat/sessions"

        val T10: Instant = Instant.parse("2026-01-01T10:00:00Z")
    }
}
