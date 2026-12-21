package ru.agimate.mobile.core.platform

/**
 * Можно ли отдавать адрес системе на открытие: только `https` с непустым хостом.
 *
 * Повторяет вторую линию защиты `ViewLinkOpener`: схема и хост перепроверяются прямо перед
 * последним выходом из приложения наружу — `javascript:`, `intent:`, `file:` и прочие схемы не
 * должны доходить ни до браузера, ни до `Intent(ACTION_VIEW)`.
 *
 * Разбор намеренно ручной, без платформенного `Uri`: в commonMain его нет, а Ktor `Url` на
 * голом `https://` подставляет хост по умолчанию вместо пустого.
 */
fun isSafeHttpsUrl(url: String): Boolean {
    val prefix = "https://"
    if (!url.startsWith(prefix, ignoreCase = true)) return false
    val rest = url.substring(prefix.length)
    val authority = rest
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    if (authority.isEmpty()) return false
    val hostPort = authority.substringAfterLast('@')
    val host = if (hostPort.startsWith("[")) {
        hostPort.substringAfter('[').substringBefore(']')
    } else {
        hostPort.substringBefore(':')
    }
    return host.isNotBlank()
}
