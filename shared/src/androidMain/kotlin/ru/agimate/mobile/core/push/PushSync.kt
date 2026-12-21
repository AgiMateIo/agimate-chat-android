package ru.agimate.mobile.core.push

import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.realtime.OpenChatTracker

/**
 * Пуш-уведомления как целое: подъём транспорта и показ пришедшего.
 *
 * Живёт от `Application`, а не от экрана: пуш приходит и когда открытых экранов нет вовсе.
 *
 * Про подписку на сервере здесь нет ничего намеренно — ею владеет [PushSubscriptions], и токен от
 * SDK уходит туда как состояние, а не как повод сходить на сервер прямо отсюда.
 */
@SingleIn(AppScope::class)
class PushSync @Inject constructor(
    private val transport: PushTransport,
    private val notifier: PushNotifier,
    private val openChats: OpenChatTracker,
    private val visibility: AppVisibility,
    private val dedup: PushDedup,
    private val subscriptions: PushSubscriptions,
    private val config: AppConfig,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    fun start() {
        if (!transport.configured) return

        // Одна корутина на всё: канал обязан существовать до первого show, а транспорт и подписки
        // поднимаются следом за ним.
        scope.launch {
            notifier.ensureChannel()
            transport.start(onMessage = ::onMessage, onToken = subscriptions::onTransportToken)
            subscriptions.start()
        }
    }

    private fun onMessage(message: PushMessage) {
        if (!shouldShowPush(message, openChats.openSessionId, visibility.visible)) {
            trace { "пуш ${message.sessionId}: переписка открыта, молчим" }
            return
        }
        if (!dedup.isNew(message.messageId)) {
            trace { "пуш ${message.messageId}: уже показывали" }
            return
        }
        trace { "пуш ${message.sessionId}: показываю" }
        scope.launch { notifier.show(message) }
    }

    private inline fun trace(message: () -> String) {
        if (config.debug) Log.i(TAG, message())
    }

    private companion object {
        const val TAG = "AgiPush"
    }
}
