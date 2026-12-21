package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.webchat.ChatSession
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Сколько простоя переписка считается устаревшей: час без активности. */
const val STALE_SESSION_MILLIS = 60 * 60 * 1000L

/** Куда входить в чат: в конкретную сессию или в новый черновик. */
sealed interface ChatStartTarget {
    data class Session(val sessionId: String) : ChatStartTarget
    data object Draft : ChatStartTarget
}

/** Устаревшая переписка — та, где не было активности дольше часа или её не было вовсе. */
fun ChatSession.isStale(now: Instant): Boolean = isStale(now, STALE_SESSION_MILLIS)

private fun ChatSession.isStale(now: Instant, staleMillis: Long): Boolean {
    val last = lastActivityAt ?: return true
    return (now - last) > staleMillis.milliseconds
}

/**
 * Правило выбора стартовой сессии при входе без явного адресата.
 *
 * Черновик важнее свежести переписки: превью контакта обещает показать именно набранное, и
 * открыть вместо него пустое поле — значит молча потерять текст на видном месте. Черновик сессии
 * вне загруженной страницы участвует наравне с загруженными: его закрытость проверит открытие.
 * Закрытость известна только для загруженных строк — их закрытые черновики отбрасываются.
 *
 * Без черновика действует правило свежести: сегодняшнюю переписку открываем, давно заброшенную —
 * только если в списке есть непрочитанное, иначе начинаем новый чат.
 */
fun chooseChatStart(
    sessions: List<ChatSession>,
    drafts: Map<String, Draft>,
    agentId: String,
    now: Instant,
    staleMillis: Long = STALE_SESSION_MILLIS,
): ChatStartTarget {
    val syntheticKey = DraftStore.draftKey(agentId)
    val sessionsById = sessions.associateBy { it.sessionId }
    val winner = drafts.values
        .filter { it.agentId == agentId && !it.isEmpty }
        .filter { it.sessionId == syntheticKey || sessionsById[it.sessionId]?.closedAt == null }
        .maxWithOrNull(
            compareBy<Draft> { draft: Draft -> draft.updatedAt }
                .thenBy { draft: Draft -> if (draft.sessionId == syntheticKey) 1 else 0 },
        )
    if (winner != null) {
        return if (winner.sessionId == syntheticKey) {
            ChatStartTarget.Draft
        } else {
            ChatStartTarget.Session(winner.sessionId)
        }
    }

    val newest = sessions.firstOrNull() ?: return ChatStartTarget.Draft
    if (!newest.isStale(now, staleMillis)) return ChatStartTarget.Session(newest.sessionId)
    val unread = sessions.firstOrNull { it.unreadCount > 0 } ?: return ChatStartTarget.Draft
    return ChatStartTarget.Session(unread.sessionId)
}

/**
 * Состояние входа чата, известное до загрузки сессий.
 *
 * `routeNew` — одноразовый флаг маршрута; `savedActiveId`/`savedResolved` переживают смерть
 * процесса и важнее неявного входа: созданная из черновика переписка не должна снова стать
 * черновиком. Явный `sessionId` маршрута (например, пуш) не отменяется ничем.
 */
data class ChatEntry(
    val routeSessionId: String?,
    val routeNew: Boolean,
    val savedActiveId: String?,
    val savedResolved: Boolean,
)

/** Явный адресат входа или `null`, если решение даёт [chooseChatStart] после загрузки списка. */
fun initialChatTarget(entry: ChatEntry): ChatStartTarget? {
    entry.routeSessionId?.takeIf { it.isNotBlank() }?.let {
        return ChatStartTarget.Session(it)
    }
    entry.savedActiveId?.takeIf { it.isNotBlank() }?.let {
        return ChatStartTarget.Session(it)
    }
    if (entry.routeNew || entry.savedResolved) return ChatStartTarget.Draft
    return null
}
