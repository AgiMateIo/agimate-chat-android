package ru.agimate.mobile.testing

import ru.agimate.mobile.core.realtime.RealtimeConnectionEvent
import ru.agimate.mobile.core.realtime.RealtimeConnectionListener
import ru.agimate.mobile.core.realtime.RealtimeSubscription
import ru.agimate.mobile.core.realtime.RealtimeSubscriptionListener
import ru.agimate.mobile.core.realtime.RealtimeSubscriptionToken
import ru.agimate.mobile.core.realtime.RealtimeTransport
import ru.agimate.mobile.core.realtime.RealtimeTransportFactory

/**
 * Транспорт real-time для тестов: записывает вызовы и даёт досылать события слушателям вручную.
 */
class FakeRealtimeTransport : RealtimeTransport {

    data class ConnectCall(
        val wsUrl: String,
        val token: String,
        val tokenProvider: suspend () -> String,
        val listener: RealtimeConnectionListener,
    )

    class SubscriptionCall(
        val channel: String,
        val positioned: Boolean,
        val recoverable: Boolean,
        val token: String?,
        val tokenProvider: suspend () -> RealtimeSubscriptionToken,
        val listener: RealtimeSubscriptionListener,
        val handle: FakeRealtimeSubscription,
    )

    val connects = mutableListOf<ConnectCall>()
    val subscriptionCalls = mutableListOf<SubscriptionCall>()
    val removedSubscriptions = mutableListOf<RealtimeSubscription>()

    var closeCount: Int = 0
        private set

    val closed: Boolean get() = closeCount > 0

    private val byChannel = mutableMapOf<String, SubscriptionCall>()

    override fun connect(
        wsUrl: String,
        token: String,
        tokenProvider: suspend () -> String,
        listener: RealtimeConnectionListener,
    ) {
        connects += ConnectCall(wsUrl, token, tokenProvider, listener)
    }

    override fun newSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenProvider: suspend () -> RealtimeSubscriptionToken,
        listener: RealtimeSubscriptionListener,
    ): RealtimeSubscription {
        val handle = FakeRealtimeSubscription(channel)
        val call = SubscriptionCall(
            channel = channel,
            positioned = positioned,
            recoverable = recoverable,
            token = token,
            tokenProvider = tokenProvider,
            listener = listener,
            handle = handle,
        )
        subscriptionCalls += call
        byChannel[channel] = call
        return handle
    }

    override fun getSubscription(channel: String): RealtimeSubscription? = byChannel[channel]?.handle

    override fun removeSubscription(subscription: RealtimeSubscription) {
        removedSubscriptions += subscription
        byChannel.values.removeAll { it.handle === subscription }
    }

    override fun close() {
        closeCount++
    }

    fun emitConnected() {
        connects.last().listener.onConnected()
    }

    fun emitConnecting(code: Int = 0, reason: String = "") {
        connects.last().listener.onConnecting(RealtimeConnectionEvent(code, reason))
    }

    fun emitDisconnected(code: Int = 0, reason: String = "") {
        connects.last().listener.onDisconnected(RealtimeConnectionEvent(code, reason))
    }

    fun emitPublication(json: String) {
        emitPublication(subscriptionCalls.last(), json.encodeToByteArray())
    }

    fun emitPublication(call: SubscriptionCall, data: ByteArray) {
        call.listener.onPublication(call.handle, data)
    }

    fun emitSubscribed(
        recovered: Boolean = true,
        wasRecovering: Boolean = false,
        call: SubscriptionCall = subscriptionCalls.last(),
    ) {
        call.listener.onSubscribed(call.handle, recovered, wasRecovering)
    }

    fun emitSubscribing(call: SubscriptionCall = subscriptionCalls.last(), code: Int = 0, reason: String = "") {
        call.listener.onSubscribing(call.handle, RealtimeConnectionEvent(code, reason))
    }

    fun emitError(cause: Throwable, call: SubscriptionCall = subscriptionCalls.last()) {
        call.listener.onError(call.handle, cause)
    }

    fun emitUnsubscribed(
        call: SubscriptionCall = subscriptionCalls.last(),
        code: Int = 0,
        reason: String = "",
    ) {
        call.listener.onUnsubscribed(call.handle, RealtimeConnectionEvent(code, reason))
    }
}

class FakeRealtimeSubscription(val channel: String) : RealtimeSubscription {
    var subscribed: Boolean = false
        private set

    override fun subscribe() {
        subscribed = true
    }
}

/** Фабрика, отдающая заранее заданный транспорт и запоминающая созданные. */
class FakeRealtimeTransportFactory(
    private val createTransport: () -> FakeRealtimeTransport = { FakeRealtimeTransport() },
) : RealtimeTransportFactory {
    val transports = mutableListOf<FakeRealtimeTransport>()

    override fun create(): RealtimeTransport = createTransport().also { transports += it }
}
