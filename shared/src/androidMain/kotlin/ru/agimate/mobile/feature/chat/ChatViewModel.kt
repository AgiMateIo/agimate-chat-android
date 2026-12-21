package ru.agimate.mobile.feature.chat

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.push.PushNotifier
import ru.agimate.mobile.core.realtime.OpenChatTracker
import ru.agimate.mobile.core.realtime.RealtimeClient
import ru.agimate.mobile.core.realtime.RealtimeEvent
import ru.agimate.mobile.core.realtime.RealtimeStatus
import ru.agimate.mobile.core.realtime.WebchatMessagePayload
import ru.agimate.mobile.core.share.AndroidUploadSources
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.share.FileStore
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.share.Sharing
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.agents.AgentNames
import ru.agimate.mobile.data.agents.AgentsRepository
import ru.agimate.mobile.data.agents.Starter
import ru.agimate.mobile.data.agents.Starters
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.files.AttachmentUploader
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.files.StoredFile
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.views.ToolCallViewSource
import ru.agimate.mobile.data.views.ViewsRepository
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.data.webchat.WebchatRepository
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Разовое действие, которое экрану нужно совершить за ViewModel.
 *
 * Запуск чужого приложения — не состояние: показать диалог выбора второй раз после поворота экрана
 * было бы не восстановлением, а сюрпризом.
 */
sealed interface ChatEffect {
    /** Готовый интент: собрать его — дело ViewModel, запустить — экрана, у него есть контекст. */
    data class Launch(val intent: Intent) : ChatEffect
}

enum class RenameTarget { AGENT, SESSION }

data class ChatUiState(
    val agentName: String = "",
    /** Выключенный агент: историю показываем, отправку запрещаем. */
    val agentEnabled: Boolean = true,
    /** Закрытая переписка: история есть, отправку сервер запрещает (400). */
    val closed: Boolean = false,
    val items: List<ChatItem> = emptyList(),
    val loading: Boolean = true,
    val loadingOlder: Boolean = false,
    val endReached: Boolean = false,
    /** Не удалось загрузить переписку. Пустая лента и обрыв связи — разные вещи, и выглядеть должны по-разному. */
    val error: UiText? = null,
    /** Не удалось дотянуть страницу постарше: лента на месте, не хватает только верха. */
    val olderError: UiText? = null,
    /** Агент сейчас работает. Гаснет приходом ответа или ошибки, а не опросом. */
    val isRunning: Boolean = false,
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val sending: Boolean = false,
    val sendError: UiText? = null,
    /** Что сейчас происходит с файлом или буфером обмена. */
    val fileNotice: FileNotice? = null,
    val realtime: RealtimeStatus = RealtimeStatus.Idle,
    /** Приветствие и подсказки агента; `null` — не пришли или агенту не положены. */
    val starters: Starters? = null,
    /**
     * Подсказки ещё в пути. Пустая переписка приходит раньше них — им нужны два запроса, — и общее
     * приглашение успевало мелькнуть перед приветствием. Ждём их недолго: см. [ChatViewModel].
     */
    val startersPending: Boolean = true,
    /** Агент переписки; `null`, пока он неизвестен. По нему открываются вью агента. */
    val agentId: String? = null,
    /** Заголовок переписки; `null`, пока сервер не сгенерировал его по первому сообщению. */
    val sessionTitle: String? = null,
    /** Что сейчас переименовывают; `null` — диалог закрыт. */
    val renaming: RenameTarget? = null,
    val renameBusy: Boolean = false,
    val renameError: UiText? = null,
    /**
     * Карточки inline-вью: дескрипторы сигналов и состояние раскрытых карточек. Живут рядом с
     * лентой, потому что рисуются из её строк и читаются одним состоянием экрана.
     */
    val inlineViews: InlineViewsState = InlineViewsState(),
    /** Открытая переписка; `null` — черновик, которого на сервере ещё нет. */
    val activeSessionId: String? = null,
    /** Вход без явного адресата ждёт решения правила выбора стартовой сессии. */
    val resolvingSessions: Boolean = false,
    /** Список переписок агента для ящика и «Недавних»; грузится в фоне и на явном входе. */
    val sessions: ChatSessionsState = ChatSessionsState(),
    /** Незаконченные сообщения, по ключу черновика/переписки — для превью строк списка. */
    val drafts: Map<String, Draft> = emptyMap(),
    /** Не удалось узнать агента переписки (вход по пушу): ящику нужен повтор. */
    val sessionLoadError: UiText? = null,
    /** Ошибка первой страницы списка на неразрешённом входе: экран выбора не случился. */
    val entryError: UiText? = null,
    /** Когда переписка закрыта; вместе с [closed]. */
    val closedAt: Instant? = null,
    /** Остановка запрошена и ждёт ответа агента или подтверждения сервера. */
    val stopping: Boolean = false,
    /** Закрытие переписки в полёте. */
    val closing: Boolean = false,
) {
    /**
     * Агент известен — из маршрута или из самой переписки. Без него нечего переименовывать
     * и неоткуда открывать вью.
     */
    val agentKnown: Boolean get() = agentId != null

    /** Черновик: на сервере переписки ещё нет, ключ — `draft:<agentId>`. */
    val isDraft: Boolean get() = activeSessionId == null

    val canSend: Boolean
        get() = agentEnabled && !closed && !sending &&
            (activeSessionId != null || agentId != null) &&
            (input.isNotBlank() || attachments.isNotEmpty()) &&
            attachments.all { it.fileId != null && !it.uploading && it.error == null }

    val composerBlockedReason: UiText?
        get() = when {
            closed -> uiText(Res.string.chat_composer_closed)
            !agentEnabled -> uiText(Res.string.chat_composer_agent_disabled)
            else -> null
        }

    /**
     * Блок над пустой сессией: первое сообщение — и он уходит. Пока лента грузится или не
     * загрузилась, пустота ещё ничего не значит.
     */
    val visibleStarters: Starters?
        get() = starters?.takeIf {
            !closed && !loading && error == null && items.isEmpty() && !isRunning && !it.isEmpty
        }

    /** Подсказка — то же сообщение: куда нельзя писать, туда нельзя и нажать. */
    val canSendStarter: Boolean
        get() = agentEnabled && !closed && !sending && (activeSessionId != null || agentId != null)

    /** Переходы, уничтожающие ViewModel, недоступны, пока сообщение в полёте. */
    val canNavigateAway: Boolean get() = !sending

    /** Останавливать есть что, только пока агент работает и остановка ещё не запрошена. */
    val canStop: Boolean get() = isRunning && !stopping
}

/** Нажатие «Остановить»: ставит ожидание ответа идемпотентно. */
fun ChatUiState.requestStop(): ChatUiState = if (stopping) this else copy(stopping = true)

/**
 * Ответ сервера на отмену. `cancelled == 0` значит, что останавливать было нечего: сообщения от
 * агента может не прийти вовсе, поэтому и ожидание, и признак работы гасим сами.
 */
fun ChatUiState.cancelAnswered(cancelled: Int): ChatUiState =
    if (cancelled == 0) copy(stopping = false, isRunning = false) else this

/** Запрос остановки не прошёл: ожидание снимается, ошибка уходит в общую полоску. */
fun ChatUiState.stopFailed(error: UiText): ChatUiState =
    copy(stopping = false, sendError = error)

/**
 * Поток сообщения от агента. `progress` подтверждает, что агент работает, а `answer`/`error`
 * заканчивают ответ и снимают ожидание остановки.
 */
fun ChatUiState.onLiveStream(stream: MessageStream): ChatUiState = when (stream) {
    MessageStream.PROGRESS -> copy(isRunning = true)
    MessageStream.ANSWER, MessageStream.ERROR -> copy(isRunning = false, stopping = false)
    MessageStream.NONE -> this
}

@AssistedInject
class ChatViewModel(
    private val repository: WebchatRepository,
    private val realtime: RealtimeClient,
    private val uploader: AttachmentUploader,
    private val uploadSources: AndroidUploadSources,
    private val drafts: DraftStore,
    private val storedFiles: FilesRepository,
    private val files: FileStore,
    private val sharing: Sharing,
    private val origins: OriginProvider,
    private val openChats: OpenChatTracker,
    private val notifications: PushNotifier,
    private val agents: AgentsRepository,
    private val agentNames: AgentNames,
    private val views: ViewsRepository,
    private val viewSource: ToolCallViewSource,
    private val timeFormat: TimeFormat,
    @Assisted private val savedState: SavedStateHandle,
) : ViewModel() {

    private val routeAgentId: String? = savedState.get<String>("agentId")?.takeIf { it.isNotBlank() }
    private val routeAgentName: String = savedState.get<String>("agentName").orEmpty()
    private val routeAgentEnabled: Boolean = savedState.get<String>("agentEnabled") != "0"
    private val routeSessionId: String? = savedState.get<String>("sessionId")?.takeIf { it.isNotBlank() }
    private val routeNew: Boolean = savedState.get<String>("new") == "1"

    /**
     * Состояние inline-карточек. Отдельный класс, а не поля ViewModel: гонки и `404`-политика
     * проверяются без Android, а сам ViewModel остаётся оркестратором. Id берётся из активной
     * переписки: у черновика его нет, а после ленивого создания он появляется без пересоздания
     * контроллера.
     */
    private val inlineViews = InlineViewsController({ activeSessionId }, viewSource, viewModelScope)

    private val activeSessionId: String? get() = _state.value.activeSessionId

    private val _state = MutableStateFlow(
        ChatUiState(
            // Пустой аргумент маршрута — тот же «агент неизвестен»: чат открылся по пушу без id.
            agentId = routeAgentId,
            agentName = routeAgentName,
            // Выключенный агент: историю показываем, отправку запрещаем. Признак приходит из
            // списка контактов — отдельного запроса за ним делать незачем.
            agentEnabled = routeAgentEnabled,
        )
    )
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    /** Лента хранится от новых к старым — как её отдаёт сервер и как рисует перевёрнутый список. */
    private var messages: List<ChatMessage> = emptyList()

    private var nextPage = 0
    private var loadOlderJob: Job? = null

    /** Срок ожидания подсказок: ответ отменяет его раньше, чем пустой экран успеет мигнуть. */
    private var startersPendingJob: Job? = null

    /** Дело с файлом — одно за раз; строка о нём — тоже одна. */
    private var fileJob: Job? = null

    /** Вложения (id и версия), за свежей подписью которых уже ходили ради картинки. */
    private val refreshedImages = mutableSetOf<String>()
    private var noticeJob: Job? = null

    /** Чем в последний раз двигали указатель прочтения — чтобы не звать сервер на каждый скролл. */
    private var lastReadMarker: String? = null

    private var slowConnectJob: Job? = null

    /**
     * Своё сообщение ушло, а запуск агента ещё не поставлен. Сервер успевает прислать в это окно
     * до трёх строк переписки — заголовок, эхо, прочтение — и все с `isRunning = false`: запуск
     * ставится после них. Применённые как есть, они гасили бы «печатает…», едва оно загорелось.
     *
     * Пока окно открыто, погасший признак из строки откладывается, а не применяется. Закрывает
     * окно строка с работающим агентом, ответ или срок — по сроку применяется последняя отложенная
     * строка: так остановка с другого устройства не потеряется, даже случившись в это же окно.
     */
    private var runGraceJob: Job? = null
    private var deferredIdleRow = false

    /** Сколько живых строк этой переписки пришло — чтобы снимок по REST не перекрыл свежую. */
    private var liveSessionRows = 0

    /** Агент переписки. Из маршрута или, при открытии по пушу, из самой переписки. */
    private var knownAgentId: String? = null

    /** Список переписок агента: создаётся, когда агент становится известен. */
    private var sessionsController: ChatSessionsController? = null
    private val entryResolver = ChatEntryResolver()

    /** Вход ждёт решения правила по первой странице (в том числе после ошибки и повтора). */
    private var entryPending = false

    /** Ключ текущего черновика: `draft:<agentId>` или id переписки. */
    private var draftKey = ""
    private val draftKeyFlow = MutableStateFlow("")

    /** Отметка «прочитано до конца» уже отправлена для этой переписки и ждёт своей строки. */
    private var readWholeMarkedFor: String? = null

    /** Набранное в хранилище: отправка без активной сессии начинается с ключа агента. */
    private val sendFlow = ChatSendFlow(ChatMessageSender(repository, drafts), drafts)

    /** Переписка, которая сейчас считается открытой для уведомлений (экран виден). */
    private var screenVisible = false
    private var openedSessionId: String? = null

    init {
        observeDrafts()
        observeDraftAttachments()
        observeRealtimeStatus()
        observeLiveEvents()
        observeInlineViews()
        resolveEntry()
        routeAgentId?.let(::learnAgent)
        // Подсказки просим один раз, когда экран действительно оказался пустым: на непустой
        // переписке они не нужны, а пока история грузится или решается вход, просить рано.
        viewModelScope.launch {
            _state.first {
                it.agentId != null && !it.loading && it.error == null && it.entryError == null &&
                    it.items.isEmpty() && !it.isRunning && !it.closed && !it.resolvingSessions
            }
            loadStarters(checkNotNull(_state.value.agentId))
        }
    }

    // ---------------------------------------------------------------- вход

    private fun resolveEntry() {
        val target = initialChatTarget(
            ChatEntry(
                routeSessionId = routeSessionId,
                routeNew = routeNew,
                savedActiveId = savedState.get<String>("activeSessionId")
                    ?.takeIf { it.isNotBlank() },
                savedResolved = savedState.get<Boolean>("resolved") == true,
            )
        )
        when (target) {
            is ChatStartTarget.Session -> applyStartTarget(target)
            ChatStartTarget.Draft -> applyStartTarget(target)
            null -> {
                if (routeAgentId == null) {
                    // Защита от недостижимого маршрута: без агента и сессии решать нечего и нечем.
                    _state.update {
                        it.copy(loading = false, startersPending = false, resolvingSessions = false)
                    }
                } else {
                    entryPending = true
                    _state.update { it.copy(resolvingSessions = true, loading = false) }
                }
            }
        }
    }

    private fun applyStartTarget(target: ChatStartTarget) {
        entryPending = false
        when (target) {
            is ChatStartTarget.Session -> {
                savedState["activeSessionId"] = target.sessionId
                savedState["resolved"] = true
                _state.update { it.copy(resolvingSessions = false, entryError = null) }
                openSessionTarget(target.sessionId)
            }
            ChatStartTarget.Draft -> {
                savedState["resolved"] = true
                val agent = knownAgentId ?: routeAgentId
                _state.update {
                    it.copy(
                        resolvingSessions = false,
                        entryError = null,
                        loading = false,
                        activeSessionId = null,
                        startersPending = if (agent == null) false else it.startersPending,
                    )
                }
                if (agent != null) {
                    bindDraftKey(DraftStore.draftKey(agent), restoreFromStore = true)
                }
            }
        }
    }

    /** Строка списка или живое событие пришло, пока вход ещё не разрешён. */
    private fun onSessionsState(sessions: ChatSessionsState) {
        _state.update { it.copy(sessions = sessions) }
        val current = _state.value
        // Решение входа ждёт первой успешной загрузки, даже если предыдущая попытка уже
        // показала ошибку: фоновый пересинк без кнопки «Повторить» тоже должен её снять.
        if (entryPending) {
            val agent = knownAgentId
            if (agent != null && sessions.loaded) {
                val target = entryResolver.decide(
                    state = sessions,
                    drafts = drafts.drafts.value,
                    agentId = agent,
                    now = Clock.System.now(),
                )
                if (target != null) applyStartTarget(target)
            } else if (current.resolvingSessions && !sessions.loaded && sessions.error != null) {
                _state.update { it.copy(resolvingSessions = false, entryError = sessions.error) }
            }
        }
        val activeId = _state.value.activeSessionId
        if (activeId != null) {
            val row = sessions.sessions.firstOrNull { it.sessionId == activeId }
            if (row != null) {
                applySessionRow(row)
                maybeMarkRead(row)
            }
        }
    }

    /** Повтор после ошибки списка. На неразрешённом входе снова показывает заглушку и решает правило. */
    fun retrySessions() {
        _state.update { current ->
            current.copy(
                entryError = null,
                resolvingSessions = current.resolvingSessions || entryPending,
            )
        }
        sessionsController?.load()
    }

    /** Следующая страница списка переписок — по кнопке «Загрузить ещё» в ящике. */
    fun loadMoreSessions() {
        sessionsController?.loadMore()
    }

    /** Повтор загрузки переписки по пушу без агента: сначала узнать, чья она. */
    fun retrySessionLoad() {
        if (activeSessionId == null) return
        _state.update { it.copy(sessionLoadError = null) }
        loadSessionState()
    }

    /**
     * Переписка выбрана правилом или явно. Вся машинерия экрана, которая раньше жила в `init`,
     * стартует здесь — для черновика она не запускается вовсе.
     */
    private fun openSessionTarget(id: String) {
        savedState["activeSessionId"] = id
        savedState["resolved"] = true
        liveSessionRows = 0
        readWholeMarkedFor = null
        lastReadMarker = null
        endRunGrace()
        bindDraftKey(id, restoreFromStore = true)
        _state.update {
            it.copy(
                activeSessionId = id,
                loading = true,
                error = null,
                closed = false,
                closedAt = null,
                sessionTitle = null,
                isRunning = false,
            )
        }
        loadFirstPage()
        loadSessionState()
        syncOpenChat()
        notifications.cancel(id)
    }

    /**
     * Сессию создала ленивая отправка из черновика. Тред остаётся на месте: история не грузится,
     * активный id просто появляется, а черновик переезжает под ключ созданной переписки.
     *
     * Окно [runGraceJob] намеренно не трогаем: его открыла отправка, которая и завела переписку, и
     * отмена окна дала бы серверной строке с `isRunning = false` погасить индикатор.
     */
    private fun onSessionCreated(session: ChatSession) {
        val id = session.sessionId
        savedState["activeSessionId"] = id
        savedState["resolved"] = true
        liveSessionRows = 0
        readWholeMarkedFor = null
        lastReadMarker = null
        // История у только что созданной переписки — ровно это первое сообщение: старше него
        // ничего нет, и автоподгрузка у верха не должна тянуть нулевую страницу.
        nextPage = 1
        // Черновик композера уже очищен/перенесён отправителем; состояние поля не восстанавливаем.
        bindDraftKey(id, restoreFromStore = false)
        _state.update {
            it.copy(
                activeSessionId = id,
                loading = false,
                endReached = true,
                error = null,
                closed = session.isClosed,
                closedAt = session.closedAt,
                sessionTitle = session.title?.takeIf(String::isNotBlank),
            )
        }
        sessionsController?.apply(session, created = true)
        loadSessionState()
        syncOpenChat()
        notifications.cancel(id)
    }

    /**
     * Переписка появилась на экране и ушла с него.
     *
     * Зовёт экран, а не `init`/`onCleared`, и в этом вся суть: открытой считалась переписка, чья
     * модель жива, — а модель живёт и тогда, когда поверх неё открыли вложения переписки или
     * человек ушёл вперёд по навигации. Уведомление в такие минуты молчало: канал уведомлений
     * считал, что человек и так всё видит. Видел он при этом совсем другой экран.
     */
    fun onScreenShown() {
        screenVisible = true
        syncOpenChat()
    }

    fun onScreenHidden() {
        screenVisible = false
        syncOpenChat()
    }

    /**
     * Единственное место, где меняется «открытая» переписка приложения: у черновика её нет, а
     * создание переписки из него включает новую в тот же момент, если экран виден.
     */
    private fun syncOpenChat() {
        val desired = if (screenVisible) activeSessionId else null
        if (desired == openedSessionId) return
        openedSessionId?.let(openChats::close)
        openedSessionId = desired
        if (desired != null) {
            openChats.open(desired)
            // Пока переписка на экране, новые уведомления о ней не показываются; висящее с прошлого
            // раза убирается здесь же — открыта ли она тапом по нему или из списка.
            notifications.cancel(desired)
        }
    }

    // ---------------------------------------------------------------- черновик

    /**
     * Карта черновиков — для превью строк списка: у одного агента их может быть несколько.
     */
    private fun observeDrafts() {
        viewModelScope.launch {
            drafts.drafts.collect { map -> _state.update { it.copy(drafts = map) } }
        }
    }

    /**
     * Вложения приходят из хранилища, а не хранятся здесь: загрузка идёт в области приложения и
     * доходит даже тогда, когда экрана уже нет. Второй источник правды дал бы состояние, зависящее
     * от того, успел ли человек уйти.
     *
     * Текст, наоборот, живёт в состоянии экрана и пишется в хранилище на ходу: снаружи его никто не
     * меняет, а круг через поток на каждой букве поле ввода не обрадует.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeDraftAttachments() {
        viewModelScope.launch {
            draftKeyFlow
                .filter { it.isNotEmpty() }
                .flatMapLatest { key ->
                    drafts.drafts
                        .map { it[key]?.attachments.orEmpty() }
                        .distinctUntilChanged()
                }
                .collect { attachments ->
                    _state.update { it.copy(attachments = attachments) }
                }
        }
    }

    /**
     * Привязать экран к ключу черновика. При входе в переписку набранное восстанавливается из
     * хранилища; при ленивом создании сессии поле и трей остаются как есть, а поток вложений
     * просто переезжает на новый ключ.
     */
    private fun bindDraftKey(newKey: String, restoreFromStore: Boolean) {
        if (newKey == draftKey) return
        draftKey = newKey
        draftKeyFlow.value = newKey
        if (!restoreFromStore) return
        val draft = drafts.draft(newKey)
        val input = draft?.text.orEmpty()
        val attachments = draft?.attachments.orEmpty()
        _state.update { it.copy(input = input, attachments = attachments) }
        if (attachments.isNotEmpty()) validateDraftAttachments(newKey, attachments)
    }

    /**
     * Файл из черновика мог уйти по сроку: у произведённого коннектором он семь дней, и удалить его
     * можно руками. Сервер проверяет каждое вложение и отказывает **всему** сообщению — то есть
     * недельный черновик с одной мёртвой картинкой не отправился бы вовсе, и виноват был бы вроде
     * бы человек.
     *
     * Поэтому проверяем на входе: живые остаются, ушедшие убираются, и об этом говорится вслух.
     *
     * Убирается только то, чего точно нет, — [FilesRepository.Lookup.Missing]. Поиск, упёршийся в
     * потолок листинга, и сетевая ошибка — не приговор файлу: сервер такое вложение, может быть,
     * ещё примет, а удаление здесь необратимо. И убирается по идентификатору из текущего черновика,
     * а не заменой на свой снимок: пока шли проверки, человек мог приложить или убрать своё.
     */
    private fun validateDraftAttachments(key: String, attachments: List<PendingAttachment>) {
        viewModelScope.launch {
            val dead = attachments.mapNotNull { attachment ->
                val fileId = attachment.fileId ?: return@mapNotNull null
                val lookup = runCatching { storedFiles.locate(fileId, name = attachment.name) }
                    .getOrElse { return@launch }
                fileId.takeIf { lookup == FilesRepository.Lookup.Missing }
            }
            if (dead.isEmpty()) return@launch
            drafts.removeAttachments(key, dead.toSet())
            notice(uiText(Res.string.draft_attachments_gone), failed = true)
        }
    }

    /** Записать черновик немедленно — по остановке экрана. */
    fun persistDraft() = drafts.flush()

    fun fileUrl(url: String): String = origins.fileUrl(url)

    fun onInputChange(value: String) {
        if (_state.value.sending) return
        _state.update { it.copy(input = value, sendError = null) }
        if (draftKey.isNotEmpty()) drafts.setText(draftKey, knownAgentId, value)
    }

    fun dismissSendError() {
        _state.update { it.copy(sendError = null) }
    }

    // ---------------------------------------------------------------- история

    /**
     * Повторить загрузку переписки после отказа.
     *
     * Отдельный вход, а не побочный эффект пролистывания: экран ошибки — единственное, что человек
     * в этот момент видит, и кнопка на нём должна вести именно сюда.
     */
    fun reload() {
        if (activeSessionId == null || _state.value.loading) return
        loadFirstPage()
    }

    /**
     * @param resync перечитать ленту поверх показанной — после разрыва, пропущенное за который не
     *               восстановилось. Без скелетона и без экрана ошибки: лента на экране цела, и
     *               менять её на заглушку из-за неудачного повтора нельзя.
     */
    private fun loadFirstPage(resync: Boolean = false) {
        val id = activeSessionId ?: return
        viewModelScope.launch {
            if (!resync) _state.update { it.copy(loading = true, error = null) }
            try {
                val page = repository.messages(id, 0)
                if (activeSessionId != id) return@launch
                // Совместимый путь: если бэкенд не резолвил дескрипторы, id разрешаются
                // эндпойнтом вызова — по одному запросу, и только в этом случае.
                inlineViews.onHistory(page.items)
                messages = if (resync) {
                    resyncNewestPage(messages, page.items)
                } else {
                    // Не присваивание: подписка живёт с самого init, и пока грузилась история, в
                    // ленту уже могли лечь живые сообщения. Второй раз их никто не пришлёт.
                    mergeHistoryPage(messages, page.items)
                }
                nextPage = 1
                lastReadMarker = page.items.firstOrNull()?.rowId
                _state.update {
                    it.copy(
                        loading = false,
                        endReached = page.isLast,
                        items = buildChatItems(messages, timeFormat),
                    )
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (activeSessionId != id) return@launch
                if (resync) return@launch
                _state.update { it.copy(loading = false, error = e.toApiException().text) }
            }
        }
    }

    /**
     * Листание вверх — это следующая страница: первая страница была концом переписки.
     *
     * После ошибки автоподгрузка молчит, пока человек не попросит повтор: иначе лента,
     * стоящая у верха, запрашивала бы упавшую страницу на каждое изменение ключей эффекта.
     */
    fun loadOlder() {
        if (_state.value.olderError != null) return
        startOlderLoad()
    }

    /** Повтор после ошибки старой страницы: снимает запрет и сразу просит ту же страницу. */
    fun retryLoadOlder() {
        if (_state.value.olderError == null) return
        _state.update { it.copy(olderError = null) }
        startOlderLoad()
    }

    private fun startOlderLoad() {
        val id = activeSessionId ?: return
        val current = _state.value
        if (current.loadingOlder || current.endReached || current.loading) return

        loadOlderJob?.cancel()
        loadOlderJob = viewModelScope.launch {
            _state.update { it.copy(loadingOlder = true, olderError = null) }
            try {
                val page = repository.messages(id, nextPage)
                if (activeSessionId != id) return@launch
                inlineViews.onHistory(page.items)
                messages = appendOlderPage(messages, page.items)
                nextPage++
                _state.update {
                    it.copy(
                        loadingOlder = false,
                        endReached = page.isLast,
                        items = buildChatItems(messages, timeFormat),
                    )
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (activeSessionId != id) return@launch
                // Своё поле, а не общее: лента уже показана, и подменять её экраном ошибки из-за
                // недостающего верха нельзя. Экран покажет строку с повтором там, где крутился
                // спиннер, — сам он повториться не может, ключи эффекта подгрузки не изменились.
                _state.update {
                    it.copy(loadingOlder = false, olderError = e.toApiException().text)
                }
            }
        }
    }

    /**
     * Состояние самой переписки: закрыта ли и работает ли агент прямо сейчас. Спрашиваем сессию по
     * идентификатору — экран открывается и по пушу, где про агента ничего не известно.
     */
    private fun loadSessionState(id: String? = activeSessionId) {
        id ?: return
        val seenBefore = liveSessionRows
        viewModelScope.launch {
            try {
                val session = repository.session(id)
                val currentActive = activeSessionId
                if (currentActive != null && currentActive != id) return@launch
                if (currentActive == id) {
                    // Пока шёл запрос, живая строка уже пришла — она свежее снимка, и снимок
                    // вернул бы погасшее «печатает…» или открыл закрытую переписку.
                    if (liveSessionRows == seenBefore) applySessionRow(session)
                    maybeMarkRead(session)
                }
                // Открыли по пушу — агент известен только из самой переписки.
                val agent = session.agentId
                if (agent != null) {
                    learnAgent(agent)
                } else if (knownAgentId == null) {
                    // Подсказки без агента не запросить, и пустой чат не должен ждать их вечно.
                    _state.update { it.copy(startersPending = false) }
                }
                _state.update { it.copy(sessionLoadError = null) }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                val currentActive = activeSessionId
                if (currentActive != null && currentActive != id) return@launch
                if (knownAgentId == null) {
                    _state.update {
                        it.copy(
                            sessionLoadError = e.toApiException().text,
                            startersPending = false,
                        )
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- real-time

    /**
     * Канал общий на всё приложение: своё отбираем по `sessionId` сообщения и по `id` строки
     * переписки. Остальным чатам бейдж и превью принесут строки списков, а не сообщения.
     */
    private fun observeLiveEvents() {
        viewModelScope.launch {
            realtime.events.collect { event ->
                when (event) {
                    is RealtimeEvent.Message -> {
                        val active = activeSessionId
                        if (active != null && event.payload.sessionId == active) {
                            applyLiveMessage(event.payload)
                            // Любое следующее сообщение открытой сессии — повод дочитать detached-
                            // результат у раскрытых карточек: сигнала на него могло не быть.
                            inlineViews.onSessionMessage()
                        }
                    }
                    is RealtimeEvent.Session -> {
                        // Список ведёт контроллер; активную строку — отдельно, для ленты и шапки.
                        sessionsController?.onEvent(event)
                        if (event.row.id == activeSessionId) {
                            liveSessionRows++
                            applySessionRow(ChatSession.from(event.row))
                        }
                    }
                    RealtimeEvent.Resync -> {
                        // Догрузка старой страницы легла бы под свежую первую с дырой между ними.
                        loadOlderJob?.cancel()
                        _state.update { it.copy(loadingOlder = false) }
                        val active = activeSessionId
                        if (active != null) {
                            loadFirstPage(resync = true)
                            loadSessionState()
                        } else if (routeSessionId != null &&
                            (knownAgentId == null || _state.value.sessionLoadError != null)
                        ) {
                            // Вход по сессии ещё не знает агента: повторяем и его загрузку.
                            loadSessionState(routeSessionId)
                        }
                        sessionsController?.onResync()
                    }
                    is RealtimeEvent.Contact -> Unit
                    // Канал общий на все сессии; чужие сигналы открытому чату не нужны.
                    is RealtimeEvent.ToolCall -> {
                        val active = activeSessionId
                        if (active != null && event.payload.sessionId == active) {
                            inlineViews.onSignal(event.payload)
                        }
                    }
                }
            }
        }
    }

    /** Состояние карточек живёт в контроллере, а экран читает его из общего `ChatUiState`. */
    private fun observeInlineViews() {
        viewModelScope.launch {
            inlineViews.state.collect { inline ->
                _state.update { it.copy(inlineViews = inline) }
            }
        }
    }

    /**
     * Строка переписки — из листинга при открытии или живьём. Закрыть переписку и остановить
     * ответ могли на другом устройстве, и узнаём мы об этом только отсюда.
     */
    private fun applySessionRow(session: ChatSession) {
        val active = activeSessionId ?: return
        if (session.sessionId != active) return
        // Правило то же, что в [closeSession]: в закрытую переписку писать нельзя, черновику там
        // висеть незачем — живучий черновик уводил бы тап по контакту в мёртвую переписку.
        if (session.isClosed) drafts.clear(active)
        val running = when {
            session.isRunning -> {
                endRunGrace()
                true
            }
            runGraceJob?.isActive == true -> {
                deferredIdleRow = true
                null
            }
            else -> false
        }
        _state.update {
            it.copy(
                closed = session.isClosed,
                closedAt = session.closedAt,
                isRunning = running ?: it.isRunning,
                sessionTitle = session.title?.takeIf(String::isNotBlank),
            )
        }
    }

    /** Своё сообщение ушло — открыть окно, в котором погасший признак из строки откладывается. */
    private fun startRunGrace() {
        runGraceJob?.cancel()
        deferredIdleRow = false
        runGraceJob = viewModelScope.launch {
            delay(RUN_GRACE_MS)
            // Запуск так и не отчитался, а строка говорит «не работает» — верим строке.
            if (deferredIdleRow) _state.update { it.copy(isRunning = false) }
            deferredIdleRow = false
        }
    }

    private fun endRunGrace() {
        runGraceJob?.cancel()
        runGraceJob = null
        deferredIdleRow = false
    }

    private fun observeRealtimeStatus() {
        viewModelScope.launch {
            realtime.status.collect(::publishRealtimeStatus)
        }
    }

    private fun publishRealtimeStatus(status: RealtimeStatus) {
        _state.update { it.copy(realtime = status) }

        slowConnectJob?.cancel()
        if (status == RealtimeStatus.Connected) return
        // Centrifugo повторяет подключение молча и бесконечно, о новых попытках не сообщая. Значит,
        // «подключаюсь» само по себе никогда не станет ошибкой, и неверный адрес WebSocket выглядит
        // как исправный чат, в который просто ничего не приходит. Считаем затянувшееся подключение
        // потерей связи — человеку важно не состояние сокета, а то, что лента больше не живая.
        slowConnectJob = viewModelScope.launch {
            delay(SLOW_CONNECT_MS)
            _state.update { it.copy(realtime = RealtimeStatus.Disconnected) }
        }
    }

    private fun applyLiveMessage(payload: WebchatMessagePayload) {
        val id = activeSessionId ?: return
        if (payload.sessionId != id) return
        val incoming = liveMessage(payload)

        val merge = mergeLiveMessage(messages, incoming)
        messages = merge.messages
        if (!merge.applied) return
        if (incoming.stream != MessageStream.NONE) endRunGrace()

        // Лента и признак работы обновляются одним разом. Двумя обновлениями заготовка ответа
        // гасла бы в одном кадре, а сам ответ встал бы в следующем — между ними лента осталась бы
        // без обоих и подпрыгнула.
        _state.update { current ->
            current.copy(items = buildChatItems(messages, timeFormat)).onLiveStream(incoming.stream)
        }
        // Сообщение агента, пришедшее в чат на экране, уже прочитано — бейдж гасим сразу.
        // Свёрнутый чат (модель в back stack) остаётся непрочитанным до возврата на экран.
        if (incoming.direction == MessageDirection.AGENT &&
            (incoming.stream == MessageStream.ANSWER || incoming.stream == MessageStream.ERROR) &&
            shouldMarkLiveMessageRead(id, openedSessionId)
        ) {
            markReadWhole(id)
        }
    }

    private fun publishItems() {
        _state.update { it.copy(items = buildChatItems(messages, timeFormat)) }
    }

    // ---------------------------------------------------------------- агент

    /** Агент стал известен — один раз на экран: повторное чтение переписки его не меняет. */
    private fun learnAgent(agentId: String) {
        if (agentId.isBlank() || knownAgentId != null) return
        knownAgentId = agentId
        // Без агента страницу нечем адресовать; карточки появляются вместе с ним.
        inlineViews.setAgentId(agentId)
        _state.update { it.copy(agentId = agentId) }
        startSessionsController(agentId)
        // Переименовать могли и в другом чате этого агента, лежащем выше в стеке.
        viewModelScope.launch {
            agentNames.of(agentId).collect { name -> _state.update { it.copy(agentName = name) } }
        }
    }

    /**
     * Список переписок агента — в фоне, для ящика и «Недавних». Первая страница запрашивается
     * сразу: на неразрешённом входе её ответ и запускает правило, а на явном входе она греется в
     * фоне. Повтор после ошибки — через [retrySessions].
     */
    private fun startSessionsController(agentId: String) {
        if (sessionsController != null) return
        val controller = ChatSessionsController(agentId, repository, viewModelScope)
        sessionsController = controller
        viewModelScope.launch {
            controller.state.collect(::onSessionsState)
        }
        controller.load()
    }

    /**
     * Прочтение целиком — один раз на открытую переписку, и только когда строка подтвердила
     * непрочитанное: до её прихода отметка ждёт (а у пуша строка приходит из [loadSessionState]).
     */
    private fun maybeMarkRead(session: ChatSession) {
        val id = activeSessionId ?: return
        if (session.sessionId != id) return
        if (session.unreadCount <= 0) return
        if (readWholeMarkedFor == id) return
        readWholeMarkedFor = id
        markReadWhole(id)
    }

    private fun markReadWhole(sessionId: String) {
        viewModelScope.launch {
            try {
                repository.markRead(sessionId, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Отметка прочтения — best-effort: следующий приход строки её повторит.
            }
        }
    }

    fun startRename(target: RenameTarget) {
        if (target == RenameTarget.AGENT && knownAgentId == null) return
        if (target == RenameTarget.SESSION && activeSessionId == null) return
        _state.update { it.copy(renaming = target, renameError = null) }
    }

    fun dismissRename() {
        if (_state.value.renameBusy) return
        _state.update { it.copy(renaming = null, renameError = null) }
    }

    /**
     * Переименовать агента или переписку — что открыто в диалоге. Ошибка остаётся в диалоге:
     * закрыть его на отказе значит потерять набранное.
     *
     * Своё имя переписки перекрывает сгенерированное насовсем, поэтому и неизменённое поле не
     * отправляется: «Сохранить» над автоматическим заголовком закрепил бы его молча.
     */
    fun rename(value: String) {
        val current = _state.value
        val target = current.renaming ?: return
        val trimmed = value.trim()
        if (trimmed.isEmpty() || current.renameBusy) return
        val agent = knownAgentId
        val session = activeSessionId
        if (target == RenameTarget.AGENT && agent == null) return
        if (target == RenameTarget.SESSION && session == null) return
        val unchanged = when (target) {
            RenameTarget.AGENT -> current.agentName
            RenameTarget.SESSION -> current.sessionTitle
        }
        if (trimmed == unchanged) {
            dismissRename()
            return
        }
        _state.update { it.copy(renameBusy = true, renameError = null) }
        viewModelScope.launch {
            try {
                val renamed: (ChatUiState) -> ChatUiState = when (target) {
                    RenameTarget.AGENT -> {
                        val saved = agents.rename(checkNotNull(agent), trimmed)
                        ({ it.copy(agentName = saved) })
                    }
                    RenameTarget.SESSION -> {
                        val saved = repository.renameSession(checkNotNull(session), trimmed)
                        sessionsController?.apply(saved)
                        val title = saved.title ?: trimmed
                        ({ it.copy(sessionTitle = title) })
                    }
                }
                _state.update { renamed(it).copy(renaming = null, renameBusy = false) }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                _state.update { it.copy(renameBusy = false, renameError = e.toApiException().text) }
            }
        }
    }

    // ---------------------------------------------------------------- подсказки

    /**
     * Приветствие и подсказки — один раз на пустой экран. Не пришли — пустой чат обходится без них,
     * ошибку показывать не о чем.
     *
     * Ждём их недолго: пустая переписка приходит раньше подсказок, и общее приглашение успевало бы
     * мелькнуть перед приветствием. Пока ждём, экран не показывает плейсхолдер; после срока —
     * показывает то, что есть.
     */
    private fun loadStarters(agentId: String) {
        startersPendingJob?.cancel()
        _state.update { it.copy(startersPending = true) }
        startersPendingJob = viewModelScope.launch {
            delay(STARTERS_WAIT_MS)
            _state.update { it.copy(startersPending = false) }
        }
        viewModelScope.launch {
            val starters = runCatching { agents.forChat(agentId) }.getOrNull()
            startersPendingJob?.cancel()
            startersPendingJob = null
            _state.update { it.copy(starters = starters, startersPending = false) }
        }
    }

    /** Нажатие на подсказку — обычное сообщение; набранное в поле при этом не трогается. */
    fun sendStarter(starter: Starter) {
        if (!_state.value.canSendStarter) return
        dispatch(input = starter.text, attachments = emptyList(), fromComposer = false)
    }

    /** Подсказка навыка уходит сразу, не дожидаясь сервера: `404` и повтор итог не меняют. */
    fun hideStarter(starter: Starter) {
        if (_state.value.sending) return
        val agent = knownAgentId ?: return
        if (!starter.hideable) return
        val index = _state.value.starters?.items?.indexOf(starter)?.takeIf { it >= 0 } ?: return
        _state.update { state ->
            state.copy(starters = state.starters?.let { s -> s.copy(items = s.items - starter) })
        }
        viewModelScope.launch {
            runCatching { agents.hide(agent, starter) }
                .onFailure { error ->
                    // На сервере она осталась и вернётся в следующем чате — экран не должен врать.
                    _state.update { state ->
                        state.copy(
                            starters = state.starters?.let { s ->
                                if (starter in s.items) s
                                else s.copy(items = s.items.toMutableList().apply {
                                    add(index.coerceAtMost(size), starter)
                                })
                            },
                            sendError = error.toApiException().text,
                        )
                    }
                }
        }
    }

    // ---------------------------------------------------------------- отправка

    /**
     * Поле ввода не блокируется, пока агент отвечает: сообщение, отправленное во время ответа,
     * подхватывается тем же ответом — это штатный сценарий, а не гонка.
     */
    fun send() {
        val current = _state.value
        if (!current.canSend) return
        dispatch(
            input = current.input,
            attachments = current.attachments,
            fromComposer = true,
        )
    }

    /**
     * @param fromComposer сообщение собрано в поле ввода — его и черновик пора очистить. Подсказка
     *                     уходит мимо поля, и набранное там остаётся.
     */
    private fun dispatch(
        input: String,
        attachments: List<PendingAttachment>,
        fromComposer: Boolean,
    ) {
        if (_state.value.sending) return
        val startingSessionId = activeSessionId
        val prepared = sendFlow.prepare(
            activeSessionId = startingSessionId,
            agentId = knownAgentId,
            draftKey = draftKey,
            input = input,
            attachments = attachments,
            fromComposer = fromComposer,
        )
        val localId = checkNotNull(prepared.optimistic.localId)
        messages = listOf(prepared.optimistic) + messages
        _state.update {
            val sent = it.copy(sending = true, sendError = null, items = buildChatItems(messages, timeFormat))
            if (fromComposer) sent.copy(input = "", attachments = emptyList()) else sent
        }

        startRunGrace()
        viewModelScope.launch {
            val completion = sendFlow.execute(
                prepared = prepared,
                activeSessionId = startingSessionId,
                onSessionCreated = { session -> onSessionCreated(session) },
                isDelivered = ::deliveredLocally,
            )
            when (val outcome = completion.outcome) {
                is SendOutcome.Sent -> {
                    updateLocal(localId) { it.copy(pending = false, messageId = outcome.messageId) }
                    _state.update { it.copy(sending = false, isRunning = true) }
                }
                is SendOutcome.Failed -> {
                    if (completion.delivered) {
                        // Эхо уже пришло: сообщение в переписке есть, жалоба устарела.
                        _state.update { it.copy(sending = false, isRunning = true, sendError = null) }
                    } else {
                        endRunGrace()
                        messages = messages.filterNot { it.localId == localId }
                        publishItems()
                        if (prepared.fromComposer) {
                            sendFlow.restore(prepared, outcome.finalKey)
                            _state.update {
                                it.copy(
                                    input = prepared.text.orEmpty(),
                                    attachments = prepared.attachments,
                                    sending = false,
                                    isRunning = false,
                                    sendError = outcome.error.text,
                                )
                            }
                            if (outcome.finalKey != draftKey) {
                                bindDraftKey(outcome.finalKey, restoreFromStore = true)
                            }
                        } else {
                            _state.update {
                                it.copy(
                                    sending = false,
                                    isRunning = false,
                                    sendError = outcome.error.text,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** Дошло ли сообщение, несмотря на неудачу запроса: `messageId` даёт только сервер. */
    private fun deliveredLocally(localId: String): Boolean =
        messages.any { it.localId == localId && it.messageId != null }

    private fun updateLocal(localId: String, transform: (ChatMessage) -> ChatMessage) {
        val index = messages.indexOfFirst { it.localId == localId }
        if (index < 0) return
        messages = messages.toMutableList().apply { this[index] = transform(this[index]) }
        publishItems()
    }

    // ---------------------------------------------------------------- вложения

    fun addAttachments(uris: List<Uri>) {
        if (_state.value.sending) return
        val key = draftKey.takeIf { it.isNotEmpty() } ?: return
        val current = _state.value.attachments
        val room = AttachmentUploader.MAX_ATTACHMENTS - current.size
        if (room <= 0) {
            _state.update { it.copy(sendError = uiText(Res.string.chat_attachments_limit)) }
            return
        }

        val selected = uris.take(room)
        viewModelScope.launch {
            val accepted = selected.map { uri ->
                uploader.describe(uploadSources.source(uri), Uuid.random().toString())
            }
            // Загрузку ведёт хранилище черновиков: в его области она переживает уход с экрана.
            drafts.attach(key, knownAgentId, accepted)
        }
    }

    /**
     * Прикрепить файл, который уже лежит на сервере: `fileId` у него есть, загружать нечего.
     *
     * Лимит общий с локальными вложениями — считает их сервер, а не экран. Повтор молча
     * игнорируется: один и тот же файл двумя частями одного сообщения смысла не имеет.
     */
    fun attachStored(file: StoredFile) {
        if (_state.value.sending) return
        val key = draftKey.takeIf { it.isNotEmpty() } ?: return
        val current = _state.value.attachments
        if (current.any { it.fileId == file.id }) return
        if (current.size >= AttachmentUploader.MAX_ATTACHMENTS) {
            _state.update { it.copy(sendError = uiText(Res.string.chat_attachments_limit)) }
            return
        }
        drafts.attach(
            sessionId = key,
            agentId = knownAgentId,
            items = listOf(
                PendingAttachment(
                    localId = Uuid.random().toString(),
                    name = file.name.orEmpty(),
                    mime = file.mime,
                    sizeBytes = file.size,
                    source = null,
                    fileId = file.id,
                    uploading = false,
                )
            ),
        )
    }

    fun removeAttachment(localId: String) {
        if (_state.value.sending) return
        if (draftKey.isEmpty()) return
        drafts.removeAttachment(draftKey, localId)
    }

    // ------------------------------------------------- поделиться и сохранить

    /** Текст сообщения — наружу. Вложения у сообщения свои действия, они не про текст. */
    fun shareMessage(message: ChatMessage) {
        val text = message.text?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch { handOff(sharing.shareText(text)) }
    }

    fun copyMessage(message: ChatMessage) {
        val text = message.text?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            sharing.copy(text)
            if (!sharing.clipboardConfirmsItself) notice(uiText(Res.string.file_copied))
        }
    }

    fun openAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_opening) { file ->
        handOff(sharing.openFile(files.cache(file), file.mime))
        null
    }

    fun shareAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_preparing) { file ->
        handOff(sharing.shareFile(files.cache(file), file.mime))
        null
    }

    fun saveAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_saving) { file ->
        uiText(
            when (files.save(file)) {
                SavedTo.GALLERY -> Res.string.file_saved_gallery
                SavedTo.DOWNLOADS -> Res.string.file_saved_downloads
            }
        )
    }

    /** Разрешения на память не дали. Промолчать нельзя: нажатие осталось бы без всякого ответа. */
    fun onSaveDenied() = notice(uiText(Res.string.file_save_denied), failed = true)

    /** Снимок не состоялся: файл негде завести или камеры не нашлось. */
    fun onPhotoFailed() = notice(uiText(Res.string.error_photo_failed), failed = true)

    /**
     * Общая обвязка действий с файлом: скачать его нужно всем троим, и все трое делают это не
     * мгновенно.
     *
     * [block] возвращает строку, которой заканчивается дело, или `null`, если дальше говорит уже
     * не приложение: диалог выбора и так виден, и подпись под ним была бы лишней.
     */
    private fun withFile(
        attachment: Attachment,
        progress: StringResource,
        block: suspend (RemoteFile) -> UiText?,
    ) {
        if (attachment.fileId == null) {
            // Своё сообщение, пока сервер не подтвердил отправку: файла на той стороне ещё нет.
            notice(uiText(Res.string.file_not_uploaded_yet), failed = true)
            return
        }
        // Второй тап не запускает вторую закачку: 50 МБ по мобильной сети качаются небыстро.
        if (fileJob?.isActive == true) return

        fileJob = viewModelScope.launch {
            working(progress)
            try {
                val done = withFreshLink(attachment, block)
                if (done == null) clearNotice() else notice(done)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                notice(e.toApiException().text, failed = true)
            }
        }
    }

    /**
     * Одна повторная попытка со свежей подписью.
     *
     * `403` на скачивании значит, что переписка открыта давно: подпись живёт пятнадцать минут. Файл
     * при этом на месте, и говорить человеку про доступ — врать. Ссылки нет вовсе у только что
     * отправленного своего вложения — там она и не приходила, и путь ровно тот же.
     *
     * Не нашлось в истории — вложение пропало вместе с сообщением. Удалённый или истёкший файл
     * скажет о себе сам: по свежей подписи придёт `404`.
     */
    private suspend fun withFreshLink(
        attachment: Attachment,
        block: suspend (RemoteFile) -> UiText?,
    ): UiText? {
        val fileId = checkNotNull(attachment.fileId)
        val address = attachment.url?.takeIf { it.isNotBlank() }?.let(origins::fileUrl)
        if (address != null) {
            try {
                return block(attachment.remote(address))
            } catch (_: ApiException.Forbidden) {
                // Ниже — вторая и последняя попытка.
            }
        }

        val fresh = freshUrl(attachment) ?: throw ApiException.NotFound(
            uiText(Res.string.error_file_gone),
            "file $fileId v${attachment.version} gone from history",
        )
        // Вложение запоминает новый адрес: следующему действию ходить за ним второй раз незачем.
        patchUrl(fileId, attachment.version, fresh)
        return block(attachment.remote(origins.fileUrl(fresh)))
    }

    /**
     * Картинка не нарисовалась. Почти всегда это протухшая подпись, а не потерянный доступ, — идём
     * за свежей, и пузырь перерисуется сам по новому адресу.
     *
     * Загрузчик картинок не сообщает код отказа, поэтому от бесконечного круга спасает только
     * память о том, за какими файлами уже ходили: оборванная сеть иначе гоняла бы перезапрос
     * столько раз, сколько лента успеет перерисоваться.
     */
    fun onImageFailed(attachment: Attachment) {
        val fileId = attachment.fileId ?: return
        if (!refreshedImages.add("$fileId@${attachment.version}")) return
        viewModelScope.launch {
            val fresh = runCatching { freshUrl(attachment) }.getOrNull() ?: return@launch
            patchUrl(fileId, attachment.version, fresh)
        }
    }

    /**
     * Свежая подпись — из истории, а не из листинга файлов: листинг подписывает текущую версию, а
     * вложению нужна своя. Сообщение лежит не глубже загруженного лентой; страница сверху — запас на
     * то, что живые сообщения сдвинули его вниз.
     */
    private suspend fun freshUrl(attachment: Attachment): String? {
        val id = activeSessionId ?: return null
        return repository.freshAttachmentUrl(
            sessionId = id,
            fileId = attachment.fileId ?: return null,
            version = attachment.version,
            pages = nextPage + 1,
        )
    }

    /** Подпись принадлежит версии: соседнее сообщение с тем же файлом другой версии её не получает. */
    private fun patchUrl(fileId: String, version: Int, url: String) {
        fun Attachment.matches() = this.fileId == fileId && this.version == version
        messages = messages.map { message ->
            if (message.attachments.none { it.matches() }) return@map message
            message.copy(
                attachments = message.attachments.map { if (it.matches()) it.copy(url = url) else it }
            )
        }
        publishItems()
    }

    private fun Attachment.remote(address: String) =
        RemoteFile(id = fileId, url = address, name = name, mime = mime, version = version)

    private fun handOff(intent: Intent) {
        _effects.trySend(ChatEffect.Launch(intent))
    }

    /** Строка о том, что уже случилось: гаснет сама — держать её на экране незачем. */
    private fun notice(text: UiText, failed: Boolean = false) {
        noticeJob?.cancel()
        _state.update { it.copy(fileNotice = FileNotice(text, failed)) }
        noticeJob = viewModelScope.launch {
            delay(NOTICE_MILLIS)
            _state.update { it.copy(fileNotice = null) }
        }
    }

    /** Строка о том, что происходит прямо сейчас: она и есть признак работы, гаснуть ей нельзя. */
    private fun working(text: StringResource) {
        noticeJob?.cancel()
        _state.update { it.copy(fileNotice = FileNotice(uiText(text))) }
    }

    private fun clearNotice() {
        noticeJob?.cancel()
        _state.update { it.copy(fileNotice = null) }
    }

    // ---------------------------------------------------------------- прочее

    /**
     * Остановка. Отменяем **сессию**, а не запуск: отмена одного запуска позволит стартовать
     * следующему из очереди этой же переписки. Идемпотентно, повторное нажатие безопасно.
     */
    fun stop() {
        val id = activeSessionId ?: return
        if (_state.value.stopping) return
        _state.update { it.requestStop() }
        viewModelScope.launch {
            try {
                val response = repository.cancelSession(id)
                if (activeSessionId != id) return@launch
                if (response.cancelled == 0) endRunGrace()
                _state.update { it.cancelAnswered(response.cancelled) }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (activeSessionId != id) return@launch
                _state.update { it.stopFailed(e.toApiException().text) }
            }
        }
    }

    /**
     * Закрытие гасит бейдж: сессия помечается прочитанной целиком. Экран не закрывается —
     * композер на закрытой переписке заменит плашка.
     */
    fun closeSession() {
        val id = activeSessionId ?: return
        val current = _state.value
        if (current.closed || current.closing || current.sending) return
        _state.update { it.copy(closing = true) }
        viewModelScope.launch {
            try {
                val session = repository.closeSession(id)
                if (activeSessionId != id) {
                    _state.update { it.copy(closing = false) }
                    return@launch
                }
                val closedRow = session.copy(closedAt = session.closedAt ?: Clock.System.now())
                // В закрытую переписку писать нельзя — черновику там висеть незачем.
                drafts.clear(draftKey)
                endRunGrace()
                _state.update {
                    it.copy(
                        closing = false,
                        stopping = false,
                        sendError = null,
                    )
                }
                // Строка ответа — единственный источник закрытости и заголовка, пока контроллер
                // списка ещё пуст (например, первая страница не загрузилась или переписку закрыли
                // из пуша): без этого индикатор работы и «Остановить» оставались бы на экране.
                applySessionRow(closedRow)
                sessionsController?.apply(closedRow)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (activeSessionId != id) {
                    _state.update { it.copy(closing = false) }
                    return@launch
                }
                _state.update {
                    it.copy(closing = false, sendError = e.toApiException().text)
                }
            }
        }
    }

    /**
     * Человек долистал до конца — двигаем указатель прочтения. Указатель ходит только вперёд,
     * повторный вызов со старым значением не ошибка.
     *
     * У сообщения, пришедшего по WebSocket, id строки нет — оно родилось не из листинга. Для такого
     * шлём отметку без тела: это и значит «прочитано до конца».
     */
    fun onReachedBottom() {
        val id = activeSessionId ?: return
        val newest = messages.firstOrNull() ?: return
        val marker = newest.rowId ?: newest.messageId ?: return
        if (marker == lastReadMarker) return
        lastReadMarker = marker
        // Передаётся id строки, а не messageId — иначе 400.
        viewModelScope.launch {
            try {
                repository.markRead(id, newest.rowId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Прочтение — best-effort: следующая прокрутка или приход сообщения повторит.
            }
        }
    }

    // ---------------------------------------------------------------- inline-вью

    fun expandView(descriptor: ToolCallDescriptor) = inlineViews.expand(descriptor)

    /** Свернуть: WebView уничтожается, HTML и данные вызова освобождаются. */
    fun collapseView(toolCallId: String) = inlineViews.collapse(toolCallId)

    fun retryView(descriptor: ToolCallDescriptor) = inlineViews.retry(descriptor)

    fun onViewRendererGone(toolCallId: String) = inlineViews.onRendererGone(toolCallId)

    /**
     * Вызов тула из открытой вью. Связка — из нативного состояния карточки, а не из сообщения
     * страницы; агент — из переписки.
     */
    suspend fun callViewTool(
        connectionId: String,
        name: String,
        arguments: JsonObject,
    ): JsonObject {
        val agent = knownAgentId ?: error("agent is unknown for session $activeSessionId")
        return views.callTool(agent, connectionId, name, arguments)
    }

    override fun onCleared() {
        inlineViews.clear()
        openedSessionId?.let(openChats::close)
        openedSessionId = null
        super.onCleared()
    }

    private companion object {
        /** Сколько ждать живую связь, прежде чем признать её потерянной. */
        const val SLOW_CONNECT_MS = 10_000L

        /** Сколько ждать постановки запуска после своего сообщения — с запасом на очередь. */
        const val RUN_GRACE_MS = 15_000L

        /** Сколько пустой чат ждёт подсказок, прежде чем показать общее приглашение. */
        const val STARTERS_WAIT_MS = 1_500L

        /** Сколько висит строка о законченном деле с файлом. */
        const val NOTICE_MILLIS = 4_000L
    }

    @AssistedFactory
    @ViewModelAssistedFactoryKey(ChatViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): ChatViewModel =
            create(extras.createSavedStateHandle())

        fun create(@Assisted savedState: SavedStateHandle): ChatViewModel
    }
}
