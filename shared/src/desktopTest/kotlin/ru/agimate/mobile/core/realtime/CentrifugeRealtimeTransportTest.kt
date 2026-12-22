package ru.agimate.mobile.core.realtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNull

class CentrifugeRealtimeTransportTest {

    private val listener = object : RealtimeConnectionListener {
        override fun onConnected() = Unit
        override fun onConnecting(event: RealtimeConnectionEvent) = Unit
        override fun onDisconnected(event: RealtimeConnectionEvent) = Unit
    }

    @Test
    fun `factory creates a jvm transport with an idempotent close`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val factory: RealtimeTransportFactory = CentrifugeRealtimeTransportFactory(scope)
            val transport = factory.create()
            assertIs<RealtimeTransport>(transport)
            assertNull(transport.getSubscription("user:before"))

            transport.connect(
                wsUrl = "ws://127.0.0.1:1/connection/websocket",
                token = "token",
                tokenProvider = { "token" },
                listener = listener,
            )
            assertNull(transport.getSubscription("user:test"))
            transport.close()
            transport.close()
            assertNull(transport.getSubscription("user:after"))

            // Новый транспорт, созданный фабрикой после close первого, тоже соединяется и закрывается без исключений.
            val second = factory.create()
            second.connect("ws://127.0.0.1:1/connection/websocket", "token", { "token" }, listener)
            second.close()
        } finally {
            scope.cancel()
        }
    }
}
