package ru.agimate.mobile.core.realtime

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.Logger
import ru.agimate.mobile.core.platform.NetworkMonitor
import ru.agimate.mobile.data.webchat.WebchatRepository

/**
 * Real-time поверх Centrifugo.
 *
 * Клиент не может подписаться сам: и подключение, и подписка требуют серверного токена. Токены
 * живут час, поэтому вместо ручного таймера отданы `TokenGetter`'ы — библиотека сама попросит
 * свежий и при истечении, и при реконнекте.
 *
 * Канал один — личный `user:{userId}`, и подписка на него одна на всё приложение: оттуда приходят и
 * строки списков, и сами сообщения переписок. Экраны разбирают общий поток [events] сами, по типу
 * события и его ключу.
 *
 * Имя канала приходит из ответа на запрос токенов и на клиенте не собирается: токен — это грант
 * ровно на тот канал, что назвал сервер, и разойдись имена, Centrifugo молча ответит «нет прав».
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RealtimeClient @Inject constructor(
    private val repository: WebchatRepository,
    private val urls: RealtimeUrl,
    private val network: NetworkMonitor,
    private val transportFactory: RealtimeTransportFactory,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val config: AppConfig,
    private val logger: Logger,
) : RealtimeEventsSource {
    private val connectionStatus = MutableStateFlow(RealtimeStatus.Idle)
    private val subscriptionStatus = MutableStateFlow(RealtimeStatus.Idle)

    /**
     * Худшее из соединения и подписки. Живое событие доезжает, только когда целы обе половины, и
     * целый WebSocket с умершей подпиской не должен выглядеть как «на связи».
     */
    val status: StateFlow<RealtimeStatus> =
        combine(connectionStatus, subscriptionStatus, RealtimeStatus::worseOf)
            .stateIn(scope, SharingStarted.Eagerly, RealtimeStatus.Idle)

    /**
     * Без replay: опоздавший экран получил бы устаревшую строку поверх свежей, загруженной по REST.
     * Буфер с запасом — строки хода работы длинного ответа идут сюда же плотной пачкой.
     */
    private val _events = MutableSharedFlow<RealtimeEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: SharedFlow<RealtimeEvent> = _events.asSharedFlow()

    private val lock = Mutex()

    /**
     * Текущий транспорт.
     *
     * `@Volatile`, потому что с ним сверяются слушатели транспорта со своих потоков: выброшенный
     * транспорт досылает свои события уже после замены, и его `onDisconnected` иначе затирал бы
     * статус живого соединения.
     */
    @Volatile
    private var transport: RealtimeTransport? = null

    /** Подписка на личный канал. С ней сверяются так же, как с [transport], и по той же причине. */
    @Volatile
    private var userSubscription: RealtimeSubscription? = null

    @Volatile
    private var userChannel: String? = null

    /**
     * Сколько раз подряд подписка не поднялась — от этого растёт пауза перед повтором. Атомарный:
     * растёт на потоке транспорта, а обнуляется и там, и в корутинах.
     */
    private val failedAttempts = AtomicInt(0)

    @Volatile
    private var connectJob: Job? = null

    /**
     * Поднять соединение и подписку на личный канал. Идемпотентно.
     *
     * Неудача не заканчивает попытку: сеть могла отсутствовать на старте приложения, и без повтора
     * живые события не пошли бы до перезапуска.
     */
    fun start() {
        if (connectJob?.isActive == true) return
        connectJob = scope.launch {
            var attempt = 0
            while (ensureConnected() == null) {
                awaitRetry(attempt++)
            }
        }
    }

    fun stop() {
        connectJob?.cancel()
        connectJob = null
        scope.launch {
            lock.withLock {
                userSubscription = null
                userChannel = null
                failedAttempts.store(0)

                val dying = transport
                // Обнулить до close: слушатель сверяется с этим полем, и события умирающего
                // транспорта должны отсеяться как чужие.
                transport = null
                connectionStatus.value = RealtimeStatus.Idle
                subscriptionStatus.value = RealtimeStatus.Idle
                // close, а не disconnect: disconnect рвёт только соединение, оставляя живыми
                // executor, scheduler и пул соединений — каждый разлогин протекал бы ими.
                dying?.let { runCatching { it.close() } }
            }
        }
    }

    /**
     * Пауза перед повтором: растёт вдвое от попытки к попытке, но обрывается вернувшейся сетью.
     *
     * Без второго условия чат после туннеля или лифта молчал бы ещё до минуты — интервал к тому
     * времени успевает дорасти до потолка, а связь уже есть.
     */
    private suspend fun awaitRetry(attempt: Int) {
        val backoff = (RETRY_DELAY_MS shl attempt.coerceIn(0, MAX_BACKOFF_SHIFT))
            .coerceAtMost(MAX_RETRY_DELAY_MS)
        withTimeoutOrNull(backoff) { network.becameAvailable.first() }
    }

    private suspend fun ensureConnected(): RealtimeTransport? = lock.withLock {
        transport?.let { return it }

        connectionStatus.value = RealtimeStatus.Connecting

        // Первый токен нужен до создания транспорта: из этого же ответа берутся адрес WebSocket и
        // имя личного канала.
        val bootstrap = runCatching { repository.userChannelToken() }.getOrElse {
            warn(it) { "токен личного канала: не получен" }
            connectionStatus.value = RealtimeStatus.Disconnected
            return null
        }

        val wsUrl = urls.resolve(bootstrap.wsUrl)
        trace { "подключаюсь к $wsUrl (сервер отдал ${bootstrap.wsUrl})" }
        val created = transportFactory.create()
        // Присвоить до connect: слушатель сверяется с этим полем и отбросил бы как чужие
        // собственные события, пришедшие раньше присваивания.
        transport = created
        created.connect(
            wsUrl = wsUrl,
            token = bootstrap.connectionToken,
            tokenProvider = connectionTokenProvider(),
            listener = connectionListener(created),
        )

        userChannel = bootstrap.channel
        // Перечитать и после первой подписки: экран, открытый пушем на холодном старте, грузит
        // историю, пока поднимается соединение, а у новой подписки нет позиции, с которой Centrifugo
        // дослал бы пришедшее в этот промежуток. Экранов ещё нет — сигнал никто не услышит.
        subscribe(created, bootstrap.channel, bootstrap.subscriptionToken, resyncOnSubscribed = true)
        created
    }

    /**
     * Заводит подписку на личный канал. Вызывать под [lock].
     *
     * Позиция и восстановление включены: после реконнекта Centrifugo досылает пропущенное за
     * последние часы сам, и перечитывать экраны после каждого разрыва не нужно — только когда
     * восстановить не вышло.
     *
     * @param token готовый токен подписки; `null` — пусть его добудет `tokenProvider` (так поднимают
     *              подписку заново: прежний токен к тому моменту обычно и есть причина падения)
     * @param resyncOnSubscribed у подписки нет позиции — первая или взамен умершей, — и всё, что
     *                           пришло до неё, потеряно: экранам надо перечитать себя
     */
    private fun subscribe(
        transport: RealtimeTransport,
        channel: String,
        token: String?,
        resyncOnSubscribed: Boolean,
    ) {
        val listener = object : RealtimeSubscriptionListener {
            private var resyncPending = resyncOnSubscribed

            override fun onPublication(subscription: RealtimeSubscription, data: ByteArray) {
                if (subscription !== userSubscription) return
                dispatch(channel, data)
            }

            override fun onSubscribed(
                subscription: RealtimeSubscription,
                recovered: Boolean,
                wasRecovering: Boolean,
            ) {
                if (subscription !== userSubscription) return
                val lost = wasRecovering && !recovered
                trace { "$channel: подписан, recovered=$recovered" }
                failedAttempts.store(0)
                subscriptionStatus.value = RealtimeStatus.Connected
                if (lost || resyncPending) {
                    resyncPending = false
                    trace { "$channel: пропущенное не восстановлено — экраны перечитают себя" }
                    _events.tryEmit(RealtimeEvent.Resync)
                }
            }

            override fun onSubscribing(
                subscription: RealtimeSubscription,
                event: RealtimeConnectionEvent,
            ) {
                if (subscription !== userSubscription) return
                trace { "$channel: подписывается (${event.code}) ${event.reason}" }
                subscriptionStatus.value = RealtimeStatus.Connecting
            }

            override fun onError(subscription: RealtimeSubscription, cause: Throwable) {
                warn(cause) { "$channel: ошибка подписки" }
            }

            /**
             * Библиотека сама повторяет только временные ошибки. На постоянной — «нет прав»,
             * негодный токен — подписка умирает молча и навсегда, а приложение при живом WebSocket
             * выглядит работающим. Канал единственный, поэтому поднимаем его заново.
             */
            override fun onUnsubscribed(
                subscription: RealtimeSubscription,
                event: RealtimeConnectionEvent,
            ) {
                if (subscription !== userSubscription) return
                subscriptionStatus.value = RealtimeStatus.Disconnected
                warn { "$channel: подписка снята (${event.code}) ${event.reason}" }
                scheduleResubscribe(subscription)
            }
        }

        trace { "$channel: завожу подписку" }
        val provider = subscriptionTokenProvider(channel)
        fun newSubscription() = transport.newSubscription(
            channel = channel,
            positioned = true,
            recoverable = true,
            token = token,
            tokenProvider = provider,
            listener = listener,
        )
        val subscription = runCatching { newSubscription() }
            .getOrElse {
                // В реестре осталась подписка от прошлой жизни. Своей рядом не завести, а чужая
                // пишет в чужой слушатель — снимаем и заводим заново.
                transport.getSubscription(channel)?.let { stale ->
                    runCatching { transport.removeSubscription(stale) }
                }
                runCatching { newSubscription() }.getOrNull()
            }

        userSubscription = subscription
        if (subscription == null) {
            subscriptionStatus.value = RealtimeStatus.Disconnected
            warn { "$channel: подписку завести не удалось" }
            // `onUnsubscribed` уже не придёт — некому, — и без повтора приложение осталось бы глухим.
            scheduleResubscribe(null)
            return
        }
        subscription.subscribe()
    }

    /**
     * Поднять умершую подписку. Именно новой: старая держит тот же протухший токен — библиотека
     * чистит его лишь на части кодов, — и повторный `subscribe()` упёрся бы в ту же ошибку.
     *
     * Пауза растёт от попытки к попытке. Постоянная ошибка вроде «нет прав» иначе превращается в
     * бесконечный штурм раз в три секунды, каждый круг — с HTTP-запросом за токеном и разбуженным
     * радио. Успешная подписка обнуляет счёт.
     *
     * @param dead подписка, которую заменяем; `null` — её не удалось даже завести
     */
    private fun scheduleResubscribe(dead: RealtimeSubscription?) {
        val attempt = failedAttempts.fetchAndIncrement()

        scope.launch {
            awaitRetry(attempt)
            lock.withLock {
                // Пока ждали, приложение остановили или подписку уже заменили — чинить нечего.
                if (userSubscription !== dead) return@withLock
                val live = transport ?: return@withLock
                val channel = userChannel ?: return@withLock
                dead?.let { runCatching { live.removeSubscription(it) } }
                subscribe(live, channel, token = null, resyncOnSubscribed = true)
            }
        }
    }

    /**
     * Разложить публикацию по типу. Незнакомый тип — не поломка: в канал идут и события экранов,
     * которых в приложении нет (доски, поручения), и устаревший `webchat_activity`, который сервер
     * шлёт, пока не обновились все клиенты.
     */
    private fun dispatch(channel: String, data: ByteArray) {
        val envelope = runCatching {
            ApiJson.decodeFromString(RealtimeEnvelope.serializer(), String(data, Charsets.UTF_8))
        }.getOrNull()
        val type = envelope?.type
        val payload = envelope?.payload

        if (!RealtimeEventParser.isKnown(type)) {
            trace { "$channel: пропускаю $type" }
            return
        }

        val parsed = RealtimeEventParser.parse(type, payload)
        if (parsed == null) {
            // Свой тип, а форма разошлась — иначе событие пропадёт молча.
            warn { "$channel: публикация не разобрана — ${describe(data)}" }
            return
        }
        trace { "$channel: ${parsed.describe()}" }
        _events.tryEmit(parsed)
    }

    private fun RealtimeEvent.describe(): String = when (this) {
        is RealtimeEvent.Session -> "${if (created) "новая" else "строка"} сессии ${row.id}"
        is RealtimeEvent.Contact -> "контакт ${row.agentId}, непрочитанных ${row.unreadCount}"
        is RealtimeEvent.Message -> "${payload.sessionId}: ${payload.stream} ${payload.messageId}"
        is RealtimeEvent.ToolCall ->
            "session.tool_call ${payload.sessionId}: ids ${payload.toolCallIds}"
        RealtimeEvent.Resync -> "перечитать"
    }

    private fun connectionListener(transport: RealtimeTransport) = object : RealtimeConnectionListener {
        override fun onConnected() {
            if (!isCurrent(transport)) return
            trace { "соединение установлено" }
            connectionStatus.value = RealtimeStatus.Connected
        }

        override fun onConnecting(event: RealtimeConnectionEvent) {
            if (!isCurrent(transport)) return
            trace { "подключаюсь (${event.code}) ${event.reason}" }
            connectionStatus.value = RealtimeStatus.Connecting
        }

        override fun onDisconnected(event: RealtimeConnectionEvent) {
            if (!isCurrent(transport)) return
            warn { "соединение потеряно (${event.code}) ${event.reason}" }
            connectionStatus.value = RealtimeStatus.Disconnected
        }
    }

    /**
     * Свой ли это транспорт. Выброшенный досылает события уже после замены, а статус общий — без
     * сверки его прощальное `onDisconnected` показывало бы потерю связи поверх живого соединения.
     */
    private fun isCurrent(candidate: RealtimeTransport): Boolean = candidate === transport

    /** Провайдер токена соединения: ошибка логируется и пробрасывается транспорту. */
    private fun connectionTokenProvider(): suspend () -> String =
        loggingTokenProvider("токен соединения") {
            repository.userChannelToken().connectionToken
        }

    /** Провайдер токена подписки: сервер мог сменить имя канала на лету — это видно в логе. */
    private fun subscriptionTokenProvider(channel: String): suspend () -> RealtimeSubscriptionToken =
        loggingTokenProvider("токен $channel") {
            val issued = repository.userChannelToken()
            // Сервер сменил имя канала на лету — подписка уже заведена на прежнее, и
            // свежий грант к ней не подойдёт.
            if (issued.channel != channel) warn { "$channel: токен выписан на ${issued.channel}" }
            RealtimeSubscriptionToken(channel = issued.channel, token = issued.subscriptionToken)
        }

    /**
     * Транспорт зовёт провайдер со своего потока. Ошибку логируем здесь, а не в адаптере, и
     * пробрасываем — транспорт сам решит, как ответить библиотеке.
     */
    private fun <T> loggingTokenProvider(what: String, fetch: suspend () -> T): suspend () -> T = {
        runCatching { fetch() }
            .onFailure {
                // Библиотека молча уходит в повтор с backoff — без этой строки не видно,
                // что подписка стоит именно на добыче токена.
                warn(it) { "$what: не получен" }
            }
            .getOrThrow()
    }

    /**
     * Чем описать неразобранную публикацию. Текст переписки в лог не попадает — только тип события
     * и имена полей: этого хватает, чтобы понять, разошлись ли формы, а содержимое сообщений в
     * logcat читает кто угодно.
     */
    private fun describe(data: ByteArray): String {
        val envelope = runCatching {
            ApiJson.decodeFromString(
                RealtimeEnvelope.serializer(),
                String(data, Charsets.UTF_8),
            )
        }.getOrNull() ?: return "${data.size} Б, конверт не разобран"

        val fields = (envelope.payload as? JsonObject)?.keys?.joinToString(",").orEmpty()
        return "type=${envelope.type}, поля payload: $fields"
    }

    /**
     * Ход событий real-time — только для отладочной сборки.
     *
     * В релизе этих строк нет вовсе: они несут идентификаторы сессий и пользователя, logcat читает
     * кто угодно, а поводов туда смотреть у пользователя нет. Разбирать поломку по ним всё равно
     * может только тот, кто собирает debug.
     *
     * Сообщение приходит лямбдой, а функция `inline`: в релизе не тратится даже склейка строки.
     */
    private inline fun trace(message: () -> String) {
        if (config.debug) logger.debug(TAG, message())
    }

    /** То же для поломок: в релизе молчит по той же причине. */
    private inline fun warn(error: Throwable? = null, message: () -> String) {
        if (!config.debug) return
        val text = message()
        logger.warn(TAG, text, error)
    }

    private companion object {
        const val TAG = "Realtime"

        /** Первая ступень паузы перед повтором — дальше удваивается. */
        const val RETRY_DELAY_MS = 3_000L
        const val MAX_RETRY_DELAY_MS = 60_000L

        /** Потолок удвоений: дальше пауза упирается в [MAX_RETRY_DELAY_MS]. */
        const val MAX_BACKOFF_SHIFT = 5
    }
}
