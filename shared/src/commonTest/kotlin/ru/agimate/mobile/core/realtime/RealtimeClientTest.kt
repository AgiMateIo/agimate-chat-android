package ru.agimate.mobile.core.realtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.data.webchat.CentrifugoTokenDto
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import ru.agimate.mobile.testing.FakeRealtimeTransport
import ru.agimate.mobile.testing.FakeRealtimeTransportFactory
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.MutableNetworkMonitor
import ru.agimate.mobile.testing.RecordingLogger

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeClientTest {

    private val defaultToken = CentrifugoTokenDto(
        connectionToken = "ct-1",
        subscriptionToken = "st-1",
        channel = "user:u1",
        wsUrl = "wss://centrifugo.example/connection/websocket",
    )

    private val config = AppConfig(
        debug = true,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://agimate.io",
        allowOriginOverride = false,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "test",
    )

    private fun TestScope.client(
        transportFactory: FakeRealtimeTransportFactory,
        network: MutableNetworkMonitor = MutableNetworkMonitor(),
        logger: RecordingLogger = RecordingLogger(),
        token: () -> CentrifugoTokenDto? = { defaultToken },
    ): RealtimeClient {
        val http = mockClient({ _ ->
            val dto = token()
            if (dto == null) {
                status(500)
            } else {
                jsonResponse(
                    ApiJson.encodeToString(
                        ApiEnvelope.serializer(CentrifugoTokenDto.serializer()),
                        ApiEnvelope(dto),
                    ),
                )
            }
        })
        val origins = OriginProvider(InMemorySettingsStore(), config)
        return RealtimeClient(
            repository = WebchatRepository(WebchatApi(http)),
            urls = RealtimeUrl(origins, config),
            network = network,
            transportFactory = transportFactory,
            scope = backgroundScope,
            config = config,
            logger = logger,
        )
    }

    @Test
    fun `start connects and subscribes to the personal channel`() = runTest {
        val transport = FakeRealtimeTransport()
        val client = client(FakeRealtimeTransportFactory { transport })
        runCurrent()

        client.start()
        runCurrent()

        val connect = transport.connects.single()
        assertEquals(defaultToken.wsUrl, connect.wsUrl)
        assertEquals(defaultToken.connectionToken, connect.token)

        val subscription = transport.subscriptionCalls.single()
        assertEquals(defaultToken.channel, subscription.channel)
        assertTrue(subscription.positioned)
        assertTrue(subscription.recoverable)
        assertEquals(defaultToken.subscriptionToken, subscription.token)
        assertTrue(subscription.handle.subscribed)

        assertEquals(defaultToken.connectionToken, connect.tokenProvider())
        val issued = subscription.tokenProvider()
        assertEquals(defaultToken.channel, issued.channel)
        assertEquals(defaultToken.subscriptionToken, issued.token)
    }

    @Test
    fun `known publication is emitted and unknown type is ignored`() = runTest {
        val transport = FakeRealtimeTransport()
        val client = client(FakeRealtimeTransportFactory { transport })
        val events = mutableListOf<RealtimeEvent>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        client.start()
        runCurrent()

        transport.emitConnected()
        transport.emitSubscribing()
        transport.emitSubscribed(recovered = true, wasRecovering = true)
        runCurrent()
        // Первая подписка приходит без позиции, поэтому первым приходит Resync — его и съедаем.
        assertEquals(listOf<RealtimeEvent>(RealtimeEvent.Resync), events)
        events.clear()

        transport.emitPublication(
            """{"type":"webchat.message","payload":{"sessionId":"s-1","messageId":"m-1","text":"hi"}}"""
        )
        runCurrent()

        val message = events.single() as RealtimeEvent.Message
        assertEquals("s-1", message.payload.sessionId)
        assertEquals("m-1", message.payload.messageId)

        transport.emitPublication("""{"type":"future.event","payload":{}}""")
        runCurrent()
        assertEquals(1, events.size)
    }

    @Test
    fun `subscribed after lost recovery emits Resync and connects status`() = runTest {
        val transport = FakeRealtimeTransport()
        val client = client(FakeRealtimeTransportFactory { transport })
        val events = mutableListOf<RealtimeEvent>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        client.start()
        runCurrent()

        transport.emitConnected()
        transport.emitSubscribed(recovered = true, wasRecovering = false)
        runCurrent()
        events.clear()

        transport.emitSubscribed(recovered = false, wasRecovering = true)
        runCurrent()

        assertEquals(listOf<RealtimeEvent>(RealtimeEvent.Resync), events)
        assertEquals(RealtimeStatus.Connected, client.status.value)

        // Восстановление удалось — перечитывать экранам нечего.
        events.clear()
        transport.emitSubscribed(recovered = true, wasRecovering = true)
        runCurrent()
        assertEquals(emptyList<RealtimeEvent>(), events)
    }

    @Test
    fun `unsubscribed disconnects and resubscribes after the backoff`() = runTest {
        val transport = FakeRealtimeTransport()
        val client = client(FakeRealtimeTransportFactory { transport })
        runCurrent()
        client.start()
        runCurrent()
        val dead = transport.subscriptionCalls.single()
        val deadHandle = dead.handle

        transport.emitConnected()
        transport.emitSubscribed(recovered = true, wasRecovering = false)
        runCurrent()
        assertEquals(RealtimeStatus.Connected, client.status.value)

        transport.emitUnsubscribed(code = 101, reason = "permission denied")
        runCurrent()
        assertEquals(RealtimeStatus.Disconnected, client.status.value)
        assertEquals(1, transport.subscriptionCalls.size)

        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(2, transport.subscriptionCalls.size)
        assertTrue(transport.removedSubscriptions.single() === deadHandle)
        val replacement = transport.subscriptionCalls.last()
        assertEquals(defaultToken.channel, replacement.channel)
        assertNull(replacement.token)
        assertTrue(replacement.positioned)
        assertTrue(replacement.recoverable)
        assertTrue(replacement.handle.subscribed)
    }

    @Test
    fun `network returning interrupts the backoff wait`() = runTest {
        val transport = FakeRealtimeTransport()
        val network = MutableNetworkMonitor()
        val client = client(FakeRealtimeTransportFactory { transport }, network = network)
        runCurrent()
        client.start()
        runCurrent()

        transport.emitUnsubscribed(code = 101, reason = "token expired")
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, transport.subscriptionCalls.size)

        network.emit()
        runCurrent()

        assertEquals(2, transport.subscriptionCalls.size)
    }

    @Test
    fun `stop closes the transport and resets status to idle`() = runTest {
        val transport = FakeRealtimeTransport()
        val client = client(FakeRealtimeTransportFactory { transport })
        runCurrent()
        client.start()
        runCurrent()
        transport.emitConnected()
        transport.emitSubscribed(recovered = true, wasRecovering = false)
        runCurrent()
        assertEquals(RealtimeStatus.Connected, client.status.value)

        client.stop()
        runCurrent()

        assertTrue(transport.closed)
        assertEquals(1, transport.closeCount)
        assertEquals(RealtimeStatus.Idle, client.status.value)
    }

    @Test
    fun `connection token failure is logged and rethrown to the transport`() = runTest {
        val transport = FakeRealtimeTransport()
        val logger = RecordingLogger()
        var token: CentrifugoTokenDto? = defaultToken
        val client = client(
            FakeRealtimeTransportFactory { transport },
            logger = logger,
            token = { token },
        )
        runCurrent()
        client.start()
        runCurrent()
        val connect = transport.connects.single()
        val subscription = transport.subscriptionCalls.single()

        token = null
        assertFailsWith<ApiException> { connect.tokenProvider() }
        assertFailsWith<ApiException> { subscription.tokenProvider() }

        val warnings = logger.entries.filter { it.level == RecordingLogger.Level.WARN }
        assertTrue(warnings.any { it.message == "токен соединения: не получен" && it.throwable != null })
        assertTrue(warnings.any { it.message == "токен user:u1: не получен" && it.throwable != null })
    }

    @Test
    fun `subscription token for another channel is logged`() = runTest {
        val transport = FakeRealtimeTransport()
        val logger = RecordingLogger()
        var token: CentrifugoTokenDto? = defaultToken
        val client = client(
            FakeRealtimeTransportFactory { transport },
            logger = logger,
            token = { token },
        )
        runCurrent()
        client.start()
        runCurrent()
        val subscription = transport.subscriptionCalls.single()

        token = defaultToken.copy(channel = "user:someone-else", subscriptionToken = "st-2")
        val issued = subscription.tokenProvider()

        assertEquals("user:someone-else", issued.channel)
        assertEquals("st-2", issued.token)
        assertTrue(
            logger.entries.any {
                it.level == RecordingLogger.Level.WARN &&
                    it.message == "user:u1: токен выписан на user:someone-else"
            }
        )
    }
}
