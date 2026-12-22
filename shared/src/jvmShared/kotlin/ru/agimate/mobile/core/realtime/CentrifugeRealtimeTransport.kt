package ru.agimate.mobile.core.realtime

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.centrifugal.centrifuge.Client
import io.github.centrifugal.centrifuge.ConnectedEvent
import io.github.centrifugal.centrifuge.ConnectingEvent
import io.github.centrifugal.centrifuge.ConnectionTokenEvent
import io.github.centrifugal.centrifuge.ConnectionTokenGetter
import io.github.centrifugal.centrifuge.DisconnectedEvent
import io.github.centrifugal.centrifuge.EventListener
import io.github.centrifugal.centrifuge.Options
import io.github.centrifugal.centrifuge.PublicationEvent
import io.github.centrifugal.centrifuge.SubscribedEvent
import io.github.centrifugal.centrifuge.SubscribingEvent
import io.github.centrifugal.centrifuge.Subscription
import io.github.centrifugal.centrifuge.SubscriptionErrorEvent
import io.github.centrifugal.centrifuge.SubscriptionEventListener
import io.github.centrifugal.centrifuge.SubscriptionOptions
import io.github.centrifugal.centrifuge.SubscriptionTokenEvent
import io.github.centrifugal.centrifuge.SubscriptionTokenGetter
import io.github.centrifugal.centrifuge.TokenCallback
import io.github.centrifugal.centrifuge.UnsubscribedEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.di.ApplicationScope

/**
 * JVM-транспорт (Android и desktop) real-time поверх Centrifuge. Единственное место, где живут
 * импорты библиотеки: оркестрация в commonMain общается с ней через [RealtimeTransport].
 *
 * Файл лежит в `src/jvmShared/kotlin`: Kotlin не даёт общего source set для JVM и Android, поэтому
 * каталог подключается к обеим целям через `kotlin.srcDir` и компилируется дважды.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CentrifugeRealtimeTransportFactory @Inject constructor(
    @param:ApplicationScope private val scope: CoroutineScope,
) : RealtimeTransportFactory {
    override fun create(): RealtimeTransport = CentrifugeRealtimeTransport(scope)
}

private class CentrifugeRealtimeTransport(private val scope: CoroutineScope) : RealtimeTransport {

    private var client: Client? = null
    private val subscriptions = mutableMapOf<Subscription, CentrifugeSubscription>()

    override fun connect(
        wsUrl: String,
        token: String,
        tokenProvider: suspend () -> String,
        listener: RealtimeConnectionListener,
    ) {
        val options = Options().apply {
            this.token = token
            tokenGetter = object : ConnectionTokenGetter() {
                override fun getConnectionToken(event: ConnectionTokenEvent, cb: TokenCallback) {
                    scope.launch {
                        runCatching { tokenProvider() }
                            .onSuccess { cb.Done(null, it) }
                            .onFailure { cb.Done(it, null) }
                    }
                }
            }
        }
        val eventListener = object : EventListener() {
            override fun onConnected(client: Client, event: ConnectedEvent) {
                listener.onConnected()
            }

            override fun onConnecting(client: Client, event: ConnectingEvent) {
                listener.onConnecting(RealtimeConnectionEvent(event.code, event.reason.orEmpty()))
            }

            override fun onDisconnected(client: Client, event: DisconnectedEvent) {
                listener.onDisconnected(RealtimeConnectionEvent(event.code, event.reason.orEmpty()))
            }
        }
        val created = Client(wsUrl, options, eventListener)
        client = created
        created.connect()
    }

    override fun newSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenProvider: suspend () -> RealtimeSubscriptionToken,
        listener: RealtimeSubscriptionListener,
    ): RealtimeSubscription {
        val options = SubscriptionOptions().apply {
            setPositioned(positioned)
            setRecoverable(recoverable)
            if (token != null) this.token = token
            tokenGetter = object : SubscriptionTokenGetter() {
                override fun getSubscriptionToken(event: SubscriptionTokenEvent, cb: TokenCallback) {
                    scope.launch {
                        runCatching { tokenProvider() }
                            .onSuccess { cb.Done(null, it.token) }
                            .onFailure { cb.Done(it, null) }
                    }
                }
            }
        }

        lateinit var wrapped: CentrifugeSubscription
        val eventListener = object : SubscriptionEventListener() {
            override fun onPublication(sub: Subscription, event: PublicationEvent) {
                listener.onPublication(wrapped, event.data)
            }

            override fun onSubscribed(sub: Subscription, event: SubscribedEvent) {
                listener.onSubscribed(
                    subscription = wrapped,
                    recovered = event.recovered == true,
                    wasRecovering = event.wasRecovering() == true,
                )
            }

            override fun onSubscribing(sub: Subscription, event: SubscribingEvent) {
                listener.onSubscribing(
                    wrapped,
                    RealtimeConnectionEvent(event.code, event.reason.orEmpty()),
                )
            }

            override fun onError(sub: Subscription, event: SubscriptionErrorEvent) {
                listener.onError(wrapped, event.error ?: event)
            }

            override fun onUnsubscribed(sub: Subscription, event: UnsubscribedEvent) {
                listener.onUnsubscribed(
                    wrapped,
                    RealtimeConnectionEvent(event.code, event.reason.orEmpty()),
                )
            }
        }

        val created = requireNotNull(client) { "connect() must be called before newSubscription()" }
            .newSubscription(channel, options, eventListener)
        wrapped = CentrifugeSubscription(created)
        subscriptions[created] = wrapped
        return wrapped
    }

    override fun getSubscription(channel: String): RealtimeSubscription? {
        val subscription = client?.getSubscription(channel) ?: return null
        return subscriptions[subscription]
            ?: CentrifugeSubscription(subscription).also { subscriptions[subscription] = it }
    }

    override fun removeSubscription(subscription: RealtimeSubscription) {
        val wrapped = subscription as? CentrifugeSubscription ?: return
        subscriptions.remove(wrapped.subscription)
        client?.removeSubscription(wrapped.subscription)
    }

    override fun close() {
        val dying = client
        client = null
        subscriptions.clear()
        dying?.let { runCatching { it.close(0) } }
    }

    private class CentrifugeSubscription(val subscription: Subscription) : RealtimeSubscription {
        override fun subscribe() {
            subscription.subscribe()
        }
    }
}
