package ru.agimate.mobile.feature.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.realtime.RealtimeEvent
import ru.agimate.mobile.core.realtime.upsertByActivity
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.WebchatRepository

data class ChatSessionsState(
    val sessions: List<ChatSession> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: UiText? = null,
    /** Ошибка пришла от догрузки следующей страницы, а не от первой. */
    val loadMoreFailed: Boolean = false,
)

/**
 * Переписки одного агента: первая страница, догрузка, живые строки и локальные правки.
 *
 * Не ViewModel: всё, кроме строк ошибок, — чистый Kotlin, который проверяется без Robolectric.
 * `ChatViewModel` создаёт контроллер, когда узнаёт агента, и складывает его `StateFlow` в
 * состояние экрана.
 *
 * Ответ страницы — снимок, снятый раньше живых событий и локальных переименований/закрытий.
 * Поэтому все изменения (живые строки и `apply`) копятся в одном оверлее, и после каждого ответа
 * страницы он накладывается заново: старый снимок не перетирает ни правку, ни свежую строку, и
 * переживает перечитывание списка.
 *
 * Одна job на загрузку и одна на догрузку: перечитывание отменяет догрузку, начатую до него, —
 * иначе её страница легла бы под свежую первую с дырой между ними.
 */
class ChatSessionsController(
    private val agentId: String,
    private val repository: WebchatRepository,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(ChatSessionsState())
    val state: StateFlow<ChatSessionsState> = _state.asStateFlow()

    private var nextPage = 0

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    /** Первая страница хоть раз загрузилась: до этого живые строки не вставляем — см. [shouldInsert]. */
    private var loaded = false

    private data class OverlayEntry(val session: ChatSession, val created: Boolean)

    /**
     * Живые строки и локальные изменения поверх серверных страниц. Ключ — id переписки, поэтому
     * два события подряд оставляют только последнее состояние строки. Флаг `created` липкий:
     * созданная строка должна вставиться, даже если её ещё нет ни на одной странице.
     */
    private val overlay = LinkedHashMap<String, OverlayEntry>()

    /** Первая страница — при открытии, по повтору и после разрыва. Скелетон только на пустом списке. */
    fun load() {
        loadMoreJob?.cancel()
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update {
                it.copy(
                    loading = it.sessions.isEmpty(),
                    loadingMore = false,
                    error = null,
                    loadMoreFailed = false,
                )
            }
            try {
                val page = repository.sessions(agentId, 0)
                nextPage = 1
                loaded = true
                _state.update { current ->
                    current.copy(
                        sessions = applyOverlay(
                            base = page.items.filter(::belongsHere),
                            endReached = page.isLast,
                        ),
                        loading = false,
                        loaded = true,
                        loadingMore = false,
                        endReached = page.isLast,
                        error = null,
                        loadMoreFailed = false,
                    )
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                _state.update {
                    it.copy(loading = false, error = e.toApiException().text, loadMoreFailed = false)
                }
            }
        }
    }

    /**
     * Следующая страница. Страницы считаются смещением от свежего края, а живые строки этот край
     * двигают: поднятая наверх переписка сдвигает окно, и её сосед приезжает второй раз. Повтор
     * отбрасываем — две строки с одним ключом роняют список.
     */
    fun loadMore() {
        val current = _state.value
        if (!current.loaded || current.loading || current.loadingMore || current.endReached) return
        if (loadJob?.isActive == true) return
        loadMoreJob = scope.launch {
            _state.update { it.copy(loadingMore = true, error = null, loadMoreFailed = false) }
            try {
                val page = repository.sessions(agentId, nextPage)
                nextPage++
                _state.update { state ->
                    val shown = state.sessions.mapTo(mutableSetOf()) { it.sessionId }
                    val base = state.sessions +
                        page.items.filter { it.sessionId !in shown && belongsHere(it) }
                    state.copy(
                        sessions = applyOverlay(base, page.isLast),
                        loadingMore = false,
                        endReached = page.isLast,
                        error = null,
                        loadMoreFailed = false,
                    )
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                _state.update {
                    it.copy(
                        loadingMore = false,
                        error = e.toApiException().text,
                        loadMoreFailed = true,
                    )
                }
            }
        }
    }

    /**
     * Живая строка переписки. Канал общий на всё приложение, поэтому чужие строки отбрасываем:
     * другого агента, другого коннектора и субагентов.
     */
    fun onEvent(event: RealtimeEvent.Session) {
        val session = ChatSession.from(event.row)
        if (!belongsHere(session)) return
        remember(session, event.created)
        _state.update { state ->
            state.copy(
                sessions = state.sessions.upsertByActivity(
                    session,
                    insertIfAbsent = shouldInsert(session, event.created, state),
                    key = ChatSession::sessionId,
                    activity = ChatSession::lastActivityAt,
                ),
            )
        }
    }

    /** Пропущенное за разрыв не восстановилось событиями — перечитываем первую страницу. */
    fun onResync() {
        load()
    }

    /**
     * Локальная строка: созданная переписка, переименованная или закрытая. Ложится в оверлей,
     * чтобы ответ страницы или перечитывание не вернули старый снимок.
     */
    fun apply(session: ChatSession, created: Boolean = false) {
        if (!belongsHere(session)) return
        remember(session, created)
        _state.update { state ->
            state.copy(
                sessions = state.sessions.upsertByActivity(
                    session,
                    insertIfAbsent = shouldInsert(session, created, state),
                    key = ChatSession::sessionId,
                    activity = ChatSession::lastActivityAt,
                ),
            )
        }
    }

    private fun remember(session: ChatSession, created: Boolean) {
        val previous = overlay[session.sessionId]
        overlay[session.sessionId] = OverlayEntry(
            session = session,
            created = created || previous?.created == true,
        )
    }

    private fun applyOverlay(base: List<ChatSession>, endReached: Boolean): List<ChatSession> {
        var sessions = base
        for (entry in overlay.values) {
            sessions = sessions.upsertByActivity(
                entry.session,
                insertIfAbsent = shouldInsert(
                    entry.session,
                    entry.created,
                    sessions,
                    endReached,
                ),
                key = ChatSession::sessionId,
                activity = ChatSession::lastActivityAt,
            )
        }
        return sessions
    }

    /**
     * Строки нет на экране — вставлять ли её.
     *
     * Список постраничный и отсортирован по свежести. Строка, свежее последней загруженной, по
     * серверному порядку уже на загруженных страницах — например, переписка с дальней страницы,
     * куда только что пришло сообщение, — и без вставки пропала бы совсем: её прежнее место
     * дочитанная страница не покажет. Строка старше последней лежит на непрочитанной странице и
     * приедет догрузкой. Созданная на этом устройстве вставляется всегда.
     *
     * До первой удачной загрузки не вставляем ничего: одна строка спрятала бы экран ошибки и
     * выдала себя за весь список.
     */
    private fun shouldInsert(
        session: ChatSession,
        created: Boolean,
        state: ChatSessionsState,
    ): Boolean = shouldInsert(session, created, state.sessions, state.endReached)

    private fun shouldInsert(
        session: ChatSession,
        created: Boolean,
        sessions: List<ChatSession>,
        endReached: Boolean,
    ): Boolean {
        if (!loaded) return false
        if (created || endReached) return true
        val at = session.lastActivityAt ?: return false
        val oldest = sessions.lastOrNull()?.lastActivityAt ?: return true
        return at >= oldest
    }

    private fun belongsHere(session: ChatSession): Boolean =
        session.agentId == agentId &&
            session.connectorCode == WebchatRepository.CONNECTOR_WEBCHAT &&
            session.parentSessionId == null
}
