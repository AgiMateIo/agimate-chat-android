package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.platform.Logger
import ru.agimate.mobile.core.realtime.OpenChatTracker

/**
 * Пуш-уведомления как целое: подъём транспорта и показ пришедшего.
 *
 * Живёт от `Application`, а не от экрана: пуш приходит и когда открытых экранов нет вовсе.
 *
 * Про подписку на сервере здесь нет ничего намеренно — ею владеет [PushSubscriptions], и токен от
 * SDK уходит туда как состояние, а не как повод сходить на сервер прямо отсюда.
 *
 * Слушатели транспорта ставятся синхронно в [start], чтобы пуш, поднявший процесс, не пришёл
 * раньше них; показ идёт под общим замком, чтобы уведомления одной переписки не обгоняли друг
 * друга.
 */
@SingleIn(AppScope::class)
class PushSync @Inject constructor(
    private val transport: PushTransport,
    private val notifier: NotificationPresenter,
    private val openChats: OpenChatTracker,
    private val visibility: AppVisibility,
    private val dedup: PushDedup,
    private val subscriptions: PushSubscriptions,
    private val config: AppConfig,
    private val logger: Logger,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val showMutex = Mutex()

    fun start() {
        if (!transport.configured) return

        // Слушатели SDK ставятся синхронно, до возврата из start(): пуш на закрытом приложении
        // поднимает процесс, и к моменту доставки они должны уже стоять. В корутине ниже только
        // канал и подписки — первый show может прийти раньше них, канал идемпотентно создаётся
        // и в самом показе.
        transport.start(onMessage = ::onMessage, onToken = subscriptions::onTransportToken)

        // Канал обязан существовать до первого show, а подписки поднимаются следом за ним.
        scope.launch {
            notifier.ensureChannel()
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
        // Замок сохраняет порядок прихода: две корутины показа одной переписки иначе разошлись бы
        // по потокам и вторая могла бы лечь в шторку раньше первой.
        scope.launch { showMutex.withLock { notifier.show(message) } }
    }

    private inline fun trace(message: () -> String) {
        if (config.debug) logger.debug(TAG, message())
    }

    private companion object {
        const val TAG = "AgiPush"
    }
}
