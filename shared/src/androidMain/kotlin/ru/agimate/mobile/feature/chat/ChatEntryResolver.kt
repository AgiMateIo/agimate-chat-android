package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.data.drafts.Draft
import kotlin.time.Instant

/**
 * Одноразовое решение правила входа (см. [chooseChatStart]).
 *
 * Правило применяется ровно один раз — по первому успешно загруженному состоянию первой страницы.
 * Живые строки и повторные эмиссии состояния после этого решения не меняют, а ошибка первой
 * страницы (`loaded == false`) решения не принимает: повтор после неё разрешится на первой
 * успешной загрузке.
 */
class ChatEntryResolver(private val staleMillis: Long = STALE_SESSION_MILLIS) {
    private var decided = false

    /** Non-null exactly once: on the first loaded first-page state. Later live updates/emissions return null. */
    fun decide(
        state: ChatSessionsState,
        drafts: Map<String, Draft>,
        agentId: String,
        now: Instant,
    ): ChatStartTarget? {
        if (decided || !state.loaded) return null
        decided = true
        return chooseChatStart(state.sessions, drafts, agentId, now, staleMillis)
    }
}
