package ru.agimate.mobile.core.views

/**
 * Доверенный документ iOS-хоста вью и его адреса.
 *
 * Как и на Android, обёртка отдаётся с отдельного origin, а вью — с отдельного адреса в
 * `<iframe sandbox="allow-scripts">`. Здесь origin задаёт собственная схема `agimateview`:
 * `WKURLSchemeHandler` обслуживает только два документа хоста, а любой другой запрос на эту схему
 * получает `403`. Внешний `https` в навигации отменяется, а сеть страницы ограничена заголовком
 * CSP и allow-list доменов.
 *
 * `HOST` — ровно `views`, без поддоменов: origin сверяется равенством, а не префиксом, иначе
 * `agimateview://views.evil` прошёл бы как «свой».
 */
internal object IosViewWrapper {

    const val SCHEME = "agimateview"
    const val HOST = "views"
    const val ORIGIN = "agimateview://views"
    const val URL = "agimateview://views/host.html"
    const val VIEW_URL = "agimateview://views/page.html"
    const val BRIDGE_NAME = "AgimateHost"

    /**
     * Политика обёртки: только её собственный скрипт и стили и кадр вью с того же origin.
     * Наследования в вью нет — документ по `src` получает свой заголовок CSP из ответа.
     */
    const val WRAPPER_CSP =
        "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "frame-src agimateview://views"

    fun build(template: String, token: String, background: String): String =
        buildViewWrapper(
            hostHtml = template,
            viewUrl = VIEW_URL,
            token = token,
            background = background,
        )
}
