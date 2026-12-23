package ru.agimate.mobile.core.platform

/**
 * Можно ли отдавать адрес системе на открытие как пользовательскую ссылку: только `https` с
 * непустым хостом.
 *
 * Повторяет вторую линию защиты `ViewLinkOpener`: схема и хост перепроверяются прямо перед
 * последним выходом из приложения наружу — `javascript:`, `intent:`, `file:` и прочие схемы не
 * должны доходить ни до браузера, ни до `Intent(ACTION_VIEW)`.
 *
 * Разбор намеренно ручной, без платформенного `Uri`: в commonMain его нет, а Ktor `Url` на
 * голом `https://` подставляет хост по умолчанию вместо пустого.
 */
fun isSafeHttpsUrl(url: String): Boolean = isSafeWebUrl(url, allowInsecure = false)

/**
 * Можно ли открыть веб-адрес в браузере приложения: `https` всегда, `http` — только при
 * [allowInsecure], и в обоих случаях хост обязан быть непустым.
 *
 * `http` разрешает лишь dev-сборка с подменой origin (`allowOriginOverride`): иначе локальный
 * сайт и API на `http://10.0.2.2` не открылись бы. Внешние пользовательские ссылки по-прежнему
 * проверяются [isSafeHttpsUrl] и `http` не пропускают.
 */
fun isSafeWebUrl(url: String, allowInsecure: Boolean = false): Boolean {
    val prefix = when {
        url.startsWith("https://", ignoreCase = true) -> "https://"
        allowInsecure && url.startsWith("http://", ignoreCase = true) -> "http://"
        else -> return false
    }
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

/**
 * Адрес сервера без шифрования: явный `http://` или адрес без схемы, который нормализуется в
 * `http://`. Такой origin разрешён, но экран настроек обязан предупредить — трафик и учётные
 * данные идут открытым текстом.
 */
fun isInsecureOrigin(origin: String): Boolean {
    val trimmed = origin.trim()
    return when {
        trimmed.startsWith("https://", ignoreCase = true) -> false
        trimmed.startsWith("http://", ignoreCase = true) -> true
        trimmed.contains("://") -> false
        else -> trimmed.isNotEmpty()
    }
}
