package ru.agimate.mobile.core.realtime

/** Токен подписки на канал и имя канала, на который он выписан сервером. */
data class RealtimeSubscriptionToken(val channel: String, val token: String)

/** Код и причина события соединения или подписки — как их называет транспорт. */
data class RealtimeConnectionEvent(val code: Int, val reason: String)

interface RealtimeConnectionListener {
    fun onConnected()
    fun onConnecting(event: RealtimeConnectionEvent)
    fun onDisconnected(event: RealtimeConnectionEvent)
}

interface RealtimeSubscriptionListener {
    fun onPublication(subscription: RealtimeSubscription, data: ByteArray)
    fun onSubscribed(subscription: RealtimeSubscription, recovered: Boolean, wasRecovering: Boolean)
    fun onSubscribing(subscription: RealtimeSubscription, event: RealtimeConnectionEvent)
    fun onError(subscription: RealtimeSubscription, cause: Throwable)
    fun onUnsubscribed(subscription: RealtimeSubscription, event: RealtimeConnectionEvent)
}

interface RealtimeSubscription { fun subscribe() }

/**
 * Транспорт real-time: соединение, подписки и доставка публикаций.
 *
 * Контракт, а не класс, ровно ради одного: оркестрация в [RealtimeClient] проверяется тестами без
 * Centrifugo. Провайдеры токенов — `suspend`, потому что библиотека зовёт их со своих потоков и
 * ждёт колбэка: транспорт сам запускает корутину в области приложения и отвечает, когда придёт
 * ответ.
 */
interface RealtimeTransport {
    fun connect(wsUrl: String, token: String, tokenProvider: suspend () -> String, listener: RealtimeConnectionListener)
    fun newSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenProvider: suspend () -> RealtimeSubscriptionToken,
        listener: RealtimeSubscriptionListener,
    ): RealtimeSubscription
    fun getSubscription(channel: String): RealtimeSubscription?
    fun removeSubscription(subscription: RealtimeSubscription)
    fun close()
}

fun interface RealtimeTransportFactory { fun create(): RealtimeTransport }
