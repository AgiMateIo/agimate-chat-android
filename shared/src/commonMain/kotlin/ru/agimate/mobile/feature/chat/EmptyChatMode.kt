package ru.agimate.mobile.feature.chat

/**
 * Что показывать на месте пустой переписки.
 *
 * Вынесено в чистую функцию: сочетаний много (черновик/существующая переписка, приветствие,
 * подсказки, недавние, загрузка и ошибка списка, закрытость), и правильность выбора проверяется
 * без Compose.
 */
enum class EmptyChatMode {
    /** Герой с приветствием (если есть) и подсказки — без недавних. */
    StartersOnly,

    /** Черновик с недавними переписками: панель недавних (и вкладка подсказок, если они есть). */
    Sections,

    /** Содержимое уже не ждётся, а показать нечего. */
    Placeholder,
}

/**
 * @param isEmpty лента пуста и уже не грузится, агент не работает и ошибки нет.
 * @param startersPending подсказки ещё в пути: пустой экран ждёт их, а не показывает плейсхолдер.
 */
fun emptyChatMode(
    isEmpty: Boolean,
    isDraft: Boolean,
    closed: Boolean,
    hasGreeting: Boolean,
    hasStarters: Boolean,
    startersPending: Boolean,
    sessionsLoading: Boolean,
    sessionsError: Boolean,
    hasRecents: Boolean,
): EmptyChatMode? {
    if (!isEmpty) return null
    if (closed) return EmptyChatMode.Placeholder
    if (isDraft && (hasRecents || sessionsLoading || sessionsError)) return EmptyChatMode.Sections
    if (startersPending && !hasGreeting && !hasStarters) return null
    return if (hasGreeting || hasStarters) EmptyChatMode.StartersOnly else EmptyChatMode.Placeholder
}
