package ru.agimate.mobile.navigation

/** Что нажали в левой колонке широкой раскладки. */
internal sealed interface LeftPaneTarget {
    data class Agent(val agentId: String, val agentName: String, val agentEnabled: Boolean) : LeftPaneTarget
    data object CreateAgent : LeftPaneTarget
    data object Profile : LeftPaneTarget
}

/** Активный агент — тот, чей чат открыт в правой колонке; на остальных экранах подсветки нет. */
internal fun activeAgentIdOf(route: String?, agentId: String?): String? =
    if (route == Routes.CHAT) agentId?.takeIf { it.isNotBlank() } else null

/**
 * Маршрут для правой колонки или `null`, если нажатие ничего не меняет: идёт отправка, этот агент
 * уже открыт или этот экран уже на вершине. Возврат «с нуля» — политика хоста: `popUpTo(WIDE_EMPTY)`
 * и переход, чтобы стек не рос и новый чат получал новый `ViewModel`.
 */
internal fun leftPaneNavigation(
    currentRoute: String?,
    activeAgentId: String?,
    canNavigateAway: Boolean,
    target: LeftPaneTarget,
): String? {
    if (!canNavigateAway) return null
    return when (target) {
        is LeftPaneTarget.Agent -> if (target.agentId == activeAgentId) {
            null
        } else {
            Routes.chat(
                agentId = target.agentId,
                agentName = target.agentName,
                agentEnabled = target.agentEnabled,
            )
        }

        LeftPaneTarget.CreateAgent -> Routes.CREATE_AGENT.takeIf { currentRoute != it }
        LeftPaneTarget.Profile -> Routes.PROFILE.takeIf { currentRoute != it }
    }
}
