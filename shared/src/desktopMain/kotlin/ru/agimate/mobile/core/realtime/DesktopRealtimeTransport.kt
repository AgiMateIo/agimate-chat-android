package ru.agimate.mobile.core.realtime

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: real-time на desktop не поднимается до фазы 5.
 * Транспорт ничего не соединяет, подписки — пустышки, а `getSubscription` всегда `null`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopRealtimeTransportFactory @Inject constructor() : RealtimeTransportFactory {
    override fun create(): RealtimeTransport = NoOpRealtimeTransport
}

private object NoOpRealtimeTransport : RealtimeTransport {

    override fun connect(
        wsUrl: String,
        token: String,
        tokenProvider: suspend () -> String,
        listener: RealtimeConnectionListener,
    ) = Unit

    override fun newSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenProvider: suspend () -> RealtimeSubscriptionToken,
        listener: RealtimeSubscriptionListener,
    ): RealtimeSubscription = NoOpSubscription

    override fun getSubscription(channel: String): RealtimeSubscription? = null

    override fun removeSubscription(subscription: RealtimeSubscription) = Unit

    override fun close() = Unit
}

private object NoOpSubscription : RealtimeSubscription {
    override fun subscribe() = Unit
}
