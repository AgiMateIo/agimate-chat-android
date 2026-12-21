package ru.agimate.mobile.core.push

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.CurrentSession
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.realtime.OpenChatTracker
import ru.agimate.mobile.data.push.PushApi
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.RecordingLogger

/**
 * Подъём пушей и показ пришедшего.
 *
 * Главное здесь — порядок: слушатели SDK обязаны встать синхронно в `start()`, иначе пуш,
 * поднявший процесс, придёт в пустоту, а уведомления одной переписки не должны обгонять друг друга
 * из-за независимых корутин.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushSyncTest {

    @Test
    fun `start registers listeners synchronously and creates the channel before subscriptions`() = runTest {
        val events = mutableListOf<String>()
        val transport = FakePushTransport(events = events)
        val notifier = RecordingNotifier(events = events)
        val sync = pushSync(transport, notifier)

        sync.start()

        // Слушатели стоят сразу, без ожидания корутин; канал и подписки ещё не тронуты.
        assertEquals(listOf("transport.start"), events)
        assertEquals(1, transport.startCalls)
        assertNotNull(transport.onMessage)
        assertNotNull(transport.onToken)
        assertEquals(0, notifier.ensureChannelCalls)
        assertEquals(0, transport.tokensCalls)

        runCurrent()

        // Канал до подписок: подписка при старте спрашивает токены у транспорта.
        assertEquals(listOf("transport.start", "ensureChannel", "transport.tokens"), events)
    }

    @Test
    fun `unconfigured transport neither starts nor creates the channel`() = runTest {
        val events = mutableListOf<String>()
        val transport = FakePushTransport(configured = false, events = events)
        val notifier = RecordingNotifier(events = events)

        pushSync(transport, notifier).start()
        runCurrent()

        assertTrue(events.isEmpty())
        assertEquals(0, transport.startCalls)
        assertEquals(0, notifier.ensureChannelCalls)
    }

    @Test
    fun `pushes for the same session are shown in arrival order`() = runTest {
        val events = mutableListOf<String>()
        val transport = FakePushTransport(events = events)
        val notifier = RecordingNotifier(events = events)
        val gate = CompletableDeferred<Unit>()
        notifier.beforeShow = { message -> if (message.messageId == "m1") gate.await() }
        val sync = pushSync(transport, notifier)
        sync.start()
        runCurrent()

        transport.onMessage!!(push("m1"))
        runCurrent()
        assertEquals(listOf("m1"), notifier.started.map { it.messageId })
        assertTrue(notifier.shown.isEmpty(), "первый ещё показывается")

        // Второй пуш приходит, пока первый ещё не показан: он ждёт замок, а не обгоняет.
        transport.onMessage!!(push("m2"))
        runCurrent()
        assertEquals(listOf("m1"), notifier.started.map { it.messageId }, "второй ждёт первого")

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("m1", "m2"), notifier.started.map { it.messageId })
        assertEquals(listOf("m1", "m2"), notifier.shown.map { it.messageId })
    }

    @Test
    fun `visible app with the open chat suppresses the push`() = runTest {
        val events = mutableListOf<String>()
        val transport = FakePushTransport(events = events)
        val notifier = RecordingNotifier(events = events)
        val openChats = OpenChatTracker()
        val visibility = FakeVisibility(visible = true)
        val sync = pushSync(transport, notifier, openChats = openChats, visibility = visibility)
        sync.start()
        runCurrent()

        openChats.open("s1")
        transport.onMessage!!(push("m1", sessionId = "s1"))
        runCurrent()
        assertTrue(notifier.shown.isEmpty(), "переписка открыта и видна — молчим")

        // Свёрнутое приложение с открытым чатом — уведомление как раз и нужно.
        visibility.visible = false
        transport.onMessage!!(push("m2", sessionId = "s1"))
        runCurrent()
        assertEquals(listOf("m2"), notifier.shown.map { it.messageId })

        // Открыт другой чат — эта переписка не на экране, показываем.
        visibility.visible = true
        transport.onMessage!!(push("m3", sessionId = "s2"))
        runCurrent()
        assertEquals(listOf("m2", "m3"), notifier.shown.map { it.messageId })
    }

    @Test
    fun `a repeated message id is shown once`() = runTest {
        val events = mutableListOf<String>()
        val transport = FakePushTransport(events = events)
        val notifier = RecordingNotifier(events = events)
        val sync = pushSync(transport, notifier)
        sync.start()
        runCurrent()

        transport.onMessage!!(push("m1", sessionId = "s1"))
        transport.onMessage!!(push("m1", sessionId = "s1"))
        runCurrent()

        assertEquals(listOf("m1"), notifier.shown.map { it.messageId })
    }

    private fun TestScope.pushSync(
        transport: FakePushTransport,
        notifier: RecordingNotifier,
        openChats: OpenChatTracker = OpenChatTracker(),
        visibility: AppVisibility = FakeVisibility(visible = false),
    ): PushSync {
        val config = AppConfig(
            debug = false,
            apiOrigin = "https://example.invalid",
            siteOrigin = "https://example.invalid",
            allowOriginOverride = false,
            useAppLink = false,
            rustoreProjectId = "test",
            appVersionName = "test",
        )
        val subscriptions = PushSubscriptions(
            transport = transport,
            api = PushApi(mockClient({ jsonResponse("""{"response":"ok"}""") })),
            registrations = EmptyRegistrationLog(),
            session = CurrentSession(
                FakeTokenStore(AuthTokens("access", "refresh", "session")),
                backgroundScope,
            ),
            scope = backgroundScope,
            config = config,
            logger = RecordingLogger(),
            clock = TokenRefresher.Clock { 1_000_000L },
        )
        return PushSync(
            transport = transport,
            notifier = notifier,
            openChats = openChats,
            visibility = visibility,
            dedup = PushDedup(),
            subscriptions = subscriptions,
            config = config,
            logger = RecordingLogger(),
            scope = backgroundScope,
        )
    }

    private fun push(messageId: String, sessionId: String = "s1") = PushMessage(
        sessionId = sessionId,
        agentId = "a1",
        agentName = "Агент",
        messageId = messageId,
        preview = "текст",
    )
}

private class FakePushTransport(
    override val configured: Boolean = true,
    private val events: MutableList<String>,
) : PushTransport {
    var startCalls = 0
        private set
    var tokensCalls = 0
        private set
    var onMessage: ((PushMessage) -> Unit)? = null
        private set
    var onToken: ((provider: String, token: String) -> Unit)? = null
        private set

    override fun start(
        onMessage: (PushMessage) -> Unit,
        onToken: (provider: String, token: String) -> Unit,
    ) {
        startCalls++
        events += "transport.start"
        this.onMessage = onMessage
        this.onToken = onToken
    }

    override suspend fun tokens(): Map<String, String> {
        tokensCalls++
        events += "transport.tokens"
        return mapOf("rustore" to "T1")
    }

    override suspend fun dropTokens(tokens: Map<String, String>) = Unit
}

private class RecordingNotifier(
    private val events: MutableList<String>,
) : NotificationPresenter {
    /** Показ вошёл в `show` — ещё до защёлки и до записи в [shown]. */
    val started = mutableListOf<PushMessage>()
    val shown = mutableListOf<PushMessage>()
    var ensureChannelCalls = 0
        private set
    var beforeShow: (suspend (PushMessage) -> Unit)? = null

    override suspend fun ensureChannel() {
        ensureChannelCalls++
        events += "ensureChannel"
    }

    override suspend fun show(message: PushMessage) {
        started += message
        beforeShow?.invoke(message)
        shown += message
    }

    override fun cancel(sessionId: String) = Unit

    override fun cancelAll() = Unit

    override fun areNotificationsEnabled(): Boolean = true
}

private class FakeVisibility(override var visible: Boolean) : AppVisibility

private class EmptyRegistrationLog : PushRegistrationLog {
    override fun read(): PushConfirmation? = null

    override fun write(confirmation: PushConfirmation) = Unit

    override fun forget() = Unit

    override fun readRevocation(): PushRevocation? = null

    override fun writeRevocation(revocation: PushRevocation?) = Unit
}
