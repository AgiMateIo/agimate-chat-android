package ru.agimate.mobile.feature.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.realtime.RealtimeClient
import ru.agimate.mobile.core.realtime.RealtimeEvent
import ru.agimate.mobile.core.realtime.RealtimeStatus
import ru.agimate.mobile.core.realtime.upsertByActivity
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.agents.AgentNames
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.webchat.Contact
import ru.agimate.mobile.data.webchat.WebchatRepository

data class ContactsUiState(
    val contacts: List<Contact> = emptyList(),
    val query: String = "",
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: UiText? = null,
    val realtime: RealtimeStatus = RealtimeStatus.Idle,
    /** Незаконченные сообщения, по агенту: у одного их может быть несколько, показываем свежий. */
    val drafts: Map<String, Draft> = emptyMap(),
) {
    val visible: List<Contact>
        get() = if (query.isBlank()) {
            contacts
        } else {
            val needle = query.trim().lowercase()
            contacts.filter {
                it.name.lowercase().contains(needle) ||
                    it.description?.lowercase()?.contains(needle) == true
            }
        }

    val isEmpty: Boolean get() = !loading && error == null && contacts.isEmpty()
}

@ViewModelKey
@ContributesIntoMap(AppScope::class)
class ContactsViewModel @Inject constructor(
    private val repository: WebchatRepository,
    private val realtime: RealtimeClient,
    private val agentNames: AgentNames,
    drafts: DraftStore,
) : ViewModel() {

    private val _state = MutableStateFlow(ContactsUiState())
    val state: StateFlow<ContactsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** Список хоть раз дочитан целиком: до этого живой контакт не вставляем — см. [observeLiveRows]. */
    private var loaded = false

    /**
     * Живые строки, пришедшие за время загрузки. Ответ REST — снимок, снятый раньше них, и без
     * повторного наложения вернул бы погасший бейдж до следующего события.
     */
    private var liveDuringLoad = mutableMapOf<String, Contact>()

    /** Последние известные переименования: накладываются и на ответ сервера, снятый до них. */
    private var renames: Map<String, String> = emptyMap()

    init {
        observeLiveRows()
        observeRealtimeStatus()
        observeAgentRenames()
        load()
        observeDrafts(drafts)
    }

    /**
     * Переименование в чате живой строки контакта не порождает, поэтому имя в списке берём из
     * [AgentNames]: список широкой раскладки не перечитывается при возврате на экран.
     */
    private fun observeAgentRenames() {
        viewModelScope.launch {
            agentNames.all().collect { map ->
                renames = map
                _state.update { current ->
                    current.copy(contacts = applyAgentRenames(current.contacts, map))
                }
            }
        }
    }

    /**
     * Черновики по агенту. У агента может быть несколько переписок и черновик в каждой — показываем
     * самый свежий, и тап ведёт именно в неё.
     */
    private fun observeDrafts(drafts: DraftStore) {
        viewModelScope.launch {
            drafts.drafts.collect { map ->
                val byAgent = map.values
                    .filter { it.agentId != null }
                    .groupBy { checkNotNull(it.agentId) }
                    .mapValues { (_, list) -> list.maxBy { it.updatedAt } }
                _state.update { it.copy(drafts = byAgent) }
            }
        }
    }

    fun load(refresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = !refresh && it.contacts.isEmpty(),
                    refreshing = refresh,
                    error = null,
                )
            }
            liveDuringLoad = mutableMapOf()
            try {
                // Экран контактов — один запрос на страницу, но искать надо по всему списку, а
                // серверного поиска у этого эндпойнта нет. Агентов у человека единицы, поэтому
                // дочитываем страницы до конца: так и поиск честный, и порядок остаётся серверным.
                val collected = mutableListOf<Contact>()
                var page = 0
                while (page < MAX_PAGES) {
                    val chunk = repository.contacts(page)
                    collected += chunk.items
                    if (chunk.isLast) break
                    page++
                }
                val merged = liveDuringLoad.values.fold(collected.toList()) { list, contact ->
                    list.upsertContact(contact, insertIfAbsent = true)
                }
                // Снимок сервера мог быть снят до переименования, которое уже знает процесс.
                val renamed = applyAgentRenames(merged, renames)
                loaded = true
                _state.update {
                    it.copy(
                        contacts = renamed,
                        loading = false,
                        refreshing = false,
                        error = null,
                    )
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = e.toApiException().text,
                    )
                }
            }
        }
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
    }

    /**
     * Строка контакта приходит целиком и заменяет прежнюю. Счётчик в ней — уже сумма по всем
     * перепискам агента: ни прибавлять к нему, ни гасить его здесь нельзя. Бейдж гаснет сам, когда
     * открытый чат отметит прочтение и сервер пришлёт строку заново.
     *
     * Дочитанный список полон, поэтому контакт, которого в нём нет, — новый агент, и его вставляем.
     * Недочитанный — нет: одна вставленная строка спрятала бы экран ошибки и выдала себя за весь
     * список.
     */
    private fun observeLiveRows() {
        viewModelScope.launch {
            realtime.events.collect { event ->
                when (event) {
                    is RealtimeEvent.Contact -> {
                        val contact = Contact.from(event.row)
                        if (loadJob?.isActive == true) liveDuringLoad[contact.agentId] = contact
                        _state.update { current ->
                            current.copy(
                                contacts = current.contacts.upsertContact(contact, insertIfAbsent = loaded)
                            )
                        }
                    }
                    RealtimeEvent.Resync -> load(refresh = false)
                    is RealtimeEvent.Session, is RealtimeEvent.Message,
                    is RealtimeEvent.ToolCall -> Unit
                }
            }
        }
    }

    private fun List<Contact>.upsertContact(contact: Contact, insertIfAbsent: Boolean) =
        upsertByActivity(
            contact,
            insertIfAbsent = insertIfAbsent,
            key = Contact::agentId,
            activity = Contact::lastActivityAt,
        )

    private fun observeRealtimeStatus() {
        viewModelScope.launch {
            realtime.status.collect { status -> _state.update { it.copy(realtime = status) } }
        }
    }

    private companion object {
        /** Защита от бесконечного дочитывания, если сервер вдруг не отдаст признак последней. */
        const val MAX_PAGES = 20
    }
}

/**
 * Подставляет новое имя контактам, чей id есть в [renames]. Порядок строк и поля остальных
 * контактов не меняются; контакт, которого в [renames] нет, остаётся как был.
 */
internal fun applyAgentRenames(
    contacts: List<Contact>,
    renames: Map<String, String>,
): List<Contact> = contacts.map { contact ->
    renames[contact.agentId]?.let { name -> contact.copy(name = name) } ?: contact
}
