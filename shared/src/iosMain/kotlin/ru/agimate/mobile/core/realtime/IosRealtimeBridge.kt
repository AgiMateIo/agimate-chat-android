@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.realtime

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSData
import platform.posix.memcpy

/**
 * Фабрика Swift-моста realtime: создаёт новый мост на каждый [IosRealtimeTransport].
 *
 * Реализуется в Swift-оболочке (поверх `centrifuge-swift`) и передаётся в `IosPlatformDeps`.
 */
interface IosRealtimeBridgeFactory {
    fun create(): IosRealtimeBridge
}

/**
 * Не-suspend фасад realtime-транспорта для Swift.
 *
 * Экспорт Kotlin/Native в Swift превращает `suspend`-функции в протоколы `KotlinSuspendFunction0`
 * и требует вызывать callback-обёртки из Swift, а `new*`-методы Objective-C переименовывает
 * (`doNew…`), поэтому Kotlin-адаптер [IosRealtimeTransport] прячет общий контракт за плоскими
 * интерфейсами без `suspend`, `ByteArray` и `Throwable`: токены запрашиваются через
 * [IosRealtimeTokenRequester], публикации приходят как `NSData`, а текст ошибки — строкой.
 * Метод называется `createSubscription`, а не `newSubscription`, чтобы имя в Swift совпадало с
 * экспортом без сюрпризов.
 */
interface IosRealtimeBridge {
    fun connect(
        wsUrl: String,
        token: String,
        tokenRequester: IosRealtimeTokenRequester,
        listener: IosRealtimeNativeConnectionListener,
    )

    fun createSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenRequester: IosRealtimeTokenRequester,
        listener: IosRealtimeNativeSubscriptionListener,
    ): IosRealtimeNativeSubscription

    fun getSubscription(channel: String): IosRealtimeNativeSubscription?

    fun removeSubscription(subscription: IosRealtimeNativeSubscription)

    fun close()
}

/** Запрос токена: Swift-мост зовёт [requestToken] и получает токен или текст ошибки в callback. */
interface IosRealtimeTokenRequester {
    fun requestToken(callback: (token: String?, errorMessage: String?) -> Unit)
}

/** Подписка на канале в представлении Swift-моста. */
interface IosRealtimeNativeSubscription {
    fun subscribe()
}

/** События соединения в представлении Swift-моста. */
interface IosRealtimeNativeConnectionListener {
    fun onConnected()
    fun onConnecting(code: Int, reason: String)
    fun onDisconnected(code: Int, reason: String)
}

/** События подписки в представлении Swift-моста; публикации — сырые `NSData`. */
interface IosRealtimeNativeSubscriptionListener {
    fun onPublication(data: NSData)
    fun onSubscribed(recovered: Boolean, wasRecovering: Boolean)
    fun onSubscribing(code: Int, reason: String)
    fun onError(message: String?)
    fun onUnsubscribed(code: Int, reason: String)
}

/**
 * Kotlin-адаптер общего [RealtimeTransport] поверх [IosRealtimeBridge].
 *
 * `suspend`-провайдеры токенов превращаются в [IosRealtimeTokenRequester]: корутина запускается
 * в области приложения, а результат или текст исключения уходит в callback, которым пользуется
 * Swift-мост. Если область уже отменена, callback получает ошибку, а не зависание. `NSData`
 * копируется в `ByteArray`, `message` ошибки подписки — в `RuntimeException`. Карта подписок
 * синхронизирована: мост может звать адаптер с потоков Centrifuge, а общий код — с корутин.
 */
class IosRealtimeTransport(
    private val bridge: IosRealtimeBridge,
    private val scope: CoroutineScope,
) : RealtimeTransport {

    private val lock = SynchronizedObject()
    private val subscriptions = mutableMapOf<String, IosRealtimeSubscription>()
    private var closed = false

    override fun connect(
        wsUrl: String,
        token: String,
        tokenProvider: suspend () -> String,
        listener: RealtimeConnectionListener,
    ) {
        bridge.connect(
            wsUrl = wsUrl,
            token = token,
            tokenRequester = requesterFor(tokenProvider),
            listener = object : IosRealtimeNativeConnectionListener {
                override fun onConnected() = listener.onConnected()

                override fun onConnecting(code: Int, reason: String) =
                    listener.onConnecting(RealtimeConnectionEvent(code, reason))

                override fun onDisconnected(code: Int, reason: String) =
                    listener.onDisconnected(RealtimeConnectionEvent(code, reason))
            },
        )
    }

    override fun newSubscription(
        channel: String,
        positioned: Boolean,
        recoverable: Boolean,
        token: String?,
        tokenProvider: suspend () -> RealtimeSubscriptionToken,
        listener: RealtimeSubscriptionListener,
    ): RealtimeSubscription {
        val subscription = IosRealtimeSubscription(channel, listener)
        val native = bridge.createSubscription(
            channel = channel,
            positioned = positioned,
            recoverable = recoverable,
            token = token,
            tokenRequester = requesterFor { tokenProvider().token },
            listener = subscription.nativeListener(),
        )
        subscription.attach(native)
        synchronized(lock) { subscriptions[channel] = subscription }
        return subscription
    }

    override fun getSubscription(channel: String): RealtimeSubscription? =
        synchronized(lock) { subscriptions[channel] }

    override fun removeSubscription(subscription: RealtimeSubscription) {
        val wrapper = subscription as? IosRealtimeSubscription ?: return
        val stored = synchronized(lock) { subscriptions.remove(wrapper.channel) }
        val native = wrapper.nativeSubscription() ?: stored?.nativeSubscription() ?: return
        val resolved = bridge.getSubscription(wrapper.channel) ?: native
        bridge.removeSubscription(resolved)
    }

    override fun close() {
        synchronized(lock) {
            subscriptions.clear()
            if (closed) return
            closed = true
        }
        bridge.close()
    }

    private fun requesterFor(provider: suspend () -> String): IosRealtimeTokenRequester =
        object : IosRealtimeTokenRequester {
            override fun requestToken(callback: (token: String?, errorMessage: String?) -> Unit) {
                requestToken(provider, callback)
            }
        }

    private fun requestToken(
        provider: suspend () -> String,
        callback: (token: String?, errorMessage: String?) -> Unit,
    ) {
        if (!scope.isActive) {
            callback(null, "realtime transport is closed")
            return
        }
        // UNDISPATCHED: провайдер без приостановки отвечает синхронно, как ждёт Swift-мост;
        // приостановка продолжится на диспетчере области.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val token = try {
                provider()
            } catch (e: Throwable) {
                callback(null, e.message ?: e.toString())
                return@launch
            }
            callback(token, null)
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        if (size == 0) return ByteArray(0)
        val source = bytes ?: return ByteArray(size)
        return ByteArray(size).also { result ->
            result.usePinned { pinned ->
                memcpy(pinned.addressOf(0), source, length)
            }
        }
    }

    private inner class IosRealtimeSubscription(
        val channel: String,
        private val listener: RealtimeSubscriptionListener,
    ) : RealtimeSubscription {
        private var native: IosRealtimeNativeSubscription? = null

        fun attach(native: IosRealtimeNativeSubscription) {
            this.native = native
        }

        fun nativeSubscription(): IosRealtimeNativeSubscription? = native

        override fun subscribe() {
            native?.subscribe()
        }

        fun nativeListener(): IosRealtimeNativeSubscriptionListener =
            object : IosRealtimeNativeSubscriptionListener {
                override fun onPublication(data: NSData) {
                    listener.onPublication(this@IosRealtimeSubscription, data.toByteArray())
                }

                override fun onSubscribed(recovered: Boolean, wasRecovering: Boolean) {
                    listener.onSubscribed(this@IosRealtimeSubscription, recovered, wasRecovering)
                }

                override fun onSubscribing(code: Int, reason: String) {
                    listener.onSubscribing(
                        this@IosRealtimeSubscription,
                        RealtimeConnectionEvent(code, reason),
                    )
                }

                override fun onError(message: String?) {
                    listener.onError(
                        this@IosRealtimeSubscription,
                        RuntimeException(message ?: "realtime subscription error"),
                    )
                }

                override fun onUnsubscribed(code: Int, reason: String) {
                    listener.onUnsubscribed(
                        this@IosRealtimeSubscription,
                        RealtimeConnectionEvent(code, reason),
                    )
                }
            }
    }
}
