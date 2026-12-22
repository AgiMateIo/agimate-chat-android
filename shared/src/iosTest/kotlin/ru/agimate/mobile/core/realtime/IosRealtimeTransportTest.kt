@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.realtime

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSData
import platform.Foundation.create
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IosRealtimeTransportTest {

    @Test
    fun `connect forwards url token and connection events`() = runTest {
        val bridge = FakeBridge()
        val transport = IosRealtimeTransport(bridge, this)
        val events = mutableListOf<String>()
        val listener = object : RealtimeConnectionListener {
            override fun onConnected() {
                events += "connected"
            }

            override fun onConnecting(event: RealtimeConnectionEvent) {
                events += "connecting:${event.code}:${event.reason}"
            }

            override fun onDisconnected(event: RealtimeConnectionEvent) {
                events += "disconnected:${event.code}:${event.reason}"
            }
        }

        transport.connect("wss://example.test/connection/websocket", "initial-token", { "provider-token" }, listener)

        assertEquals("wss://example.test/connection/websocket", bridge.connectUrl)
        assertEquals("initial-token", bridge.connectToken)

        var requestedToken: String? = null
        var requestedError: String? = "unset"
        bridge.connectRequester!!.requestToken { token, error ->
            requestedToken = token
            requestedError = error
        }
        advanceUntilIdle()
        assertEquals("provider-token", requestedToken)
        assertNull(requestedError)

        bridge.connectListener!!.onConnected()
        bridge.connectListener!!.onConnecting(1, "connecting")
        bridge.connectListener!!.onDisconnected(2, "disconnected")
        assertEquals(
            listOf("connected", "connecting:1:connecting", "disconnected:2:disconnected"),
            events,
        )
    }

    @Test
    fun `token provider error reaches callback without crashing`() = runTest {
        val bridge = FakeBridge()
        val transport = IosRealtimeTransport(bridge, this)
        val listener = object : RealtimeConnectionListener {
            override fun onConnected() = Unit
            override fun onConnecting(event: RealtimeConnectionEvent) = Unit
            override fun onDisconnected(event: RealtimeConnectionEvent) = Unit
        }

        transport.connect("ws://local", "token", { throw IllegalStateException("no token") }, listener)

        var token: String? = "unset"
        var message: String? = null
        bridge.connectRequester!!.requestToken { t, error ->
            token = t
            message = error
        }
        advanceUntilIdle()
        assertNull(token)
        assertEquals("no token", message)
    }

    @Test
    fun `token request after scope cancellation reports error`() = runTest {
        val bridge = FakeBridge()
        val scope = CoroutineScope(SupervisorJob())
        val transport = IosRealtimeTransport(bridge, scope)
        val listener = object : RealtimeConnectionListener {
            override fun onConnected() = Unit
            override fun onConnecting(event: RealtimeConnectionEvent) = Unit
            override fun onDisconnected(event: RealtimeConnectionEvent) = Unit
        }
        transport.connect("ws://local", "token", { "provider-token" }, listener)
        scope.cancel()

        var token: String? = "unset"
        var message: String? = null
        bridge.connectRequester!!.requestToken { t, error ->
            token = t
            message = error
        }
        advanceUntilIdle()
        assertNull(token)
        assertTrue(message != null)
    }

    @Test
    fun `subscription adapts native callbacks publications and removal`() = runTest {
        val bridge = FakeBridge()
        val transport = IosRealtimeTransport(bridge, this)
        val publications = mutableListOf<String>()
        val subscribed = mutableListOf<Pair<Boolean, Boolean>>()
        val errors = mutableListOf<String?>()
        val subscribing = mutableListOf<RealtimeConnectionEvent>()
        val unsubscribed = mutableListOf<RealtimeConnectionEvent>()
        val listener = object : RealtimeSubscriptionListener {
            override fun onPublication(subscription: RealtimeSubscription, data: ByteArray) {
                publications += data.decodeToString()
            }

            override fun onSubscribed(subscription: RealtimeSubscription, recovered: Boolean, wasRecovering: Boolean) {
                subscribed += recovered to wasRecovering
            }

            override fun onSubscribing(subscription: RealtimeSubscription, event: RealtimeConnectionEvent) {
                subscribing += event
            }

            override fun onError(subscription: RealtimeSubscription, cause: Throwable) {
                errors += cause.message
            }

            override fun onUnsubscribed(subscription: RealtimeSubscription, event: RealtimeConnectionEvent) {
                unsubscribed += event
            }
        }

        val subscription = transport.newSubscription(
            channel = "user:1",
            positioned = true,
            recoverable = false,
            token = "subscription-token",
            tokenProvider = { RealtimeSubscriptionToken("user:1", "fresh-token") },
            listener = listener,
        )

        assertEquals("user:1", bridge.createdChannel)
        assertEquals(true, bridge.createdPositioned)
        assertEquals(false, bridge.createdRecoverable)
        assertEquals("subscription-token", bridge.createdToken)
        assertSame(subscription, transport.getSubscription("user:1"))

        subscription.subscribe()
        assertEquals(1, bridge.nativeSubscription.subscribeCalls)

        var requestedToken: String? = null
        var requestedError: String? = "unset"
        bridge.subscriptionRequester!!.requestToken { token, error ->
            requestedToken = token
            requestedError = error
        }
        advanceUntilIdle()
        assertEquals("fresh-token", requestedToken)
        assertNull(requestedError)

        val data = "hello".encodeToByteArray()
        bridge.subscriptionListener!!.onPublication(data.toNSData())
        assertEquals(listOf("hello"), publications)

        bridge.subscriptionListener!!.onSubscribed(recovered = true, wasRecovering = false)
        assertEquals(listOf(true to false), subscribed)

        bridge.subscriptionListener!!.onSubscribing(3, "subscribing")
        assertEquals(listOf(RealtimeConnectionEvent(3, "subscribing")), subscribing)

        bridge.subscriptionListener!!.onError("boom")
        assertEquals(listOf<String?>("boom"), errors)

        bridge.subscriptionListener!!.onUnsubscribed(4, "unsubscribed")
        assertEquals(listOf(RealtimeConnectionEvent(4, "unsubscribed")), unsubscribed)

        transport.removeSubscription(subscription)
        assertNull(transport.getSubscription("user:1"))
        assertEquals(listOf<IosRealtimeNativeSubscription>(bridge.nativeSubscription), bridge.removed)
    }

    @Test
    fun `close clears subscriptions and is idempotent`() = runTest {
        val bridge = FakeBridge()
        val transport = IosRealtimeTransport(bridge, this)
        val listener = object : RealtimeSubscriptionListener {
            override fun onPublication(subscription: RealtimeSubscription, data: ByteArray) = Unit
            override fun onSubscribed(subscription: RealtimeSubscription, recovered: Boolean, wasRecovering: Boolean) = Unit
            override fun onSubscribing(subscription: RealtimeSubscription, event: RealtimeConnectionEvent) = Unit
            override fun onError(subscription: RealtimeSubscription, cause: Throwable) = Unit
            override fun onUnsubscribed(subscription: RealtimeSubscription, event: RealtimeConnectionEvent) = Unit
        }
        transport.newSubscription(
            channel = "user:2",
            positioned = false,
            recoverable = true,
            token = null,
            tokenProvider = { RealtimeSubscriptionToken("user:2", "token") },
            listener = listener,
        )
        assertTrue(transport.getSubscription("user:2") != null)

        transport.close()
        assertNull(transport.getSubscription("user:2"))
        assertEquals(1, bridge.closeCalls)

        transport.close()
        assertEquals(1, bridge.closeCalls)
    }

    private fun ByteArray.toNSData(): NSData {
        if (isEmpty()) return NSData.create(bytes = null, length = 0uL)
        return usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
    }

    private class FakeNativeSubscription : IosRealtimeNativeSubscription {
        var subscribeCalls = 0
            private set

        override fun subscribe() {
            subscribeCalls++
        }
    }

    private class FakeBridge : IosRealtimeBridge {
        var connectUrl: String? = null
        var connectToken: String? = null
        var connectRequester: IosRealtimeTokenRequester? = null
        var connectListener: IosRealtimeNativeConnectionListener? = null

        var createdChannel: String? = null
        var createdPositioned: Boolean? = null
        var createdRecoverable: Boolean? = null
        var createdToken: String? = null
        var subscriptionRequester: IosRealtimeTokenRequester? = null
        var subscriptionListener: IosRealtimeNativeSubscriptionListener? = null

        val nativeSubscription = FakeNativeSubscription()
        val active = mutableMapOf<String, IosRealtimeNativeSubscription>()
        val removed = mutableListOf<IosRealtimeNativeSubscription>()
        var closeCalls = 0
            private set

        override fun connect(
            wsUrl: String,
            token: String,
            tokenRequester: IosRealtimeTokenRequester,
            listener: IosRealtimeNativeConnectionListener,
        ) {
            connectUrl = wsUrl
            connectToken = token
            connectRequester = tokenRequester
            connectListener = listener
        }

        override fun createSubscription(
            channel: String,
            positioned: Boolean,
            recoverable: Boolean,
            token: String?,
            tokenRequester: IosRealtimeTokenRequester,
            listener: IosRealtimeNativeSubscriptionListener,
        ): IosRealtimeNativeSubscription {
            createdChannel = channel
            createdPositioned = positioned
            createdRecoverable = recoverable
            createdToken = token
            subscriptionRequester = tokenRequester
            subscriptionListener = listener
            active[channel] = nativeSubscription
            return nativeSubscription
        }

        override fun getSubscription(channel: String): IosRealtimeNativeSubscription? = active[channel]

        override fun removeSubscription(subscription: IosRealtimeNativeSubscription) {
            removed += subscription
            active.entries.removeAll { it.value === subscription }
        }

        override fun close() {
            closeCalls++
            active.clear()
        }
    }
}
