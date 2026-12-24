package ru.agimate.mobile.core.views

/**
 * Решение по сетевому запросу страницы вью: локальный, в разрешённую сеть или отказ.
 *
 * Общее правило для платформ с собственной песочницей (iOS, desktop): оно одно для подресурсов,
 * редиректов и навигации, чтобы перехват CEF/WebKit не разошёлся с заголовком CSP из [ViewPolicy].
 */
internal enum class ViewResourceDecision {
    /** Локальная схема (`data:`, `blob:`, `about:`) или документ своего origin хоста. */
    ALLOW_LOCAL,

    /** `https`-запрос на точный origin из [ViewPolicy.allowedOrigins]. */
    ALLOW_NETWORK,

    /** Всё остальное: чужой `agimateview`, не-`https` и `https` мимо allow-list. */
    BLOCK,
}

/**
 * Куда пустить сетевой запрос страницы.
 *
 * `data:`, `blob:` и `about:` — локальные данные, они не выходят в сеть. Своя схема разрешена
 * только с точным хостом [ownHost]: обёртка и вью отдаются responder'ом, а `agimateview://views.evil`
 * или `agimateview://preview` не должны получить тот же допуск. Сеть — только `https` и только на
 * точный origin, уже разрешённый [policy]. Схема сравнивается без учёта регистра, как в URL.
 */
internal fun decideViewResourceRequest(
    scheme: String?,
    host: String?,
    port: Int,
    policy: ViewPolicy,
    ownScheme: String = ViewHostAddress.SCHEME,
    ownHost: String = ViewHostAddress.HOST,
): ViewResourceDecision {
    val normalized = scheme?.lowercase()
    return when {
        normalized == "data" || normalized == "blob" || normalized == "about" ->
            ViewResourceDecision.ALLOW_LOCAL
        normalized == ownScheme.lowercase() ->
            if (host == ownHost) ViewResourceDecision.ALLOW_LOCAL else ViewResourceDecision.BLOCK
        normalized == "https" && policy.allows(normalized, host, port) ->
            ViewResourceDecision.ALLOW_NETWORK
        else -> ViewResourceDecision.BLOCK
    }
}

/** Решение по навигации страницы вью. */
internal sealed interface ViewNavigationDecision {
    /** Свой документ (`agimateview://views/...`) — пустить в любом фрейме. */
    data object Allow : ViewNavigationDecision

    /** Внешняя `https`-ссылка главного фрейма — открыть системным обработчиком. */
    data class OpenExternal(val url: String) : ViewNavigationDecision

    /** Всё остальное — погасить молча. */
    data object Cancel : ViewNavigationDecision
}

/**
 * Правило навигации для песочницы вью.
 *
 * Свои документы (`ownScheme://ownHost/...`) разрешены и главному фрейму, и подфрейму: вью живёт
 * в `iframe` на `page.html`. Внешняя `https`-ссылка главного фрейма уходит в открытие вне
 * браузера; внешние подфреймы, не-`https` и чужие хосты гасятся молча, чтобы страница не могла
 * уйти в сеть в обход CSP. [allowExternalLinks] = `false` — строгий режим одного документа
 * (например, предпросмотр HTML), где не разрешён даже внешний переход.
 */
internal class ViewNavigationRule(
    private val ownScheme: String = ViewHostAddress.SCHEME,
    private val ownHost: String = ViewHostAddress.HOST,
    private val allowExternalLinks: Boolean = true,
) {
    fun decide(
        scheme: String?,
        host: String?,
        url: String?,
        isMainFrame: Boolean,
    ): ViewNavigationDecision {
        val normalized = scheme?.lowercase()
        if (normalized == ownScheme.lowercase() && host == ownHost) {
            return ViewNavigationDecision.Allow
        }
        if (isMainFrame && allowExternalLinks && normalized == "https" && url != null) {
            return ViewNavigationDecision.OpenExternal(url)
        }
        return ViewNavigationDecision.Cancel
    }
}
