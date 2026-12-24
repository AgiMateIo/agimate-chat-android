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
 * Сами адреса и политика обёртки общие с desktop — [ViewHostAddress] и [viewWrapperCsp].
 */
internal object IosViewWrapper {

    const val SCHEME = ViewHostAddress.SCHEME
    const val HOST = ViewHostAddress.HOST
    const val ORIGIN = ViewHostAddress.ORIGIN
    const val URL = ViewHostAddress.URL
    const val VIEW_URL = ViewHostAddress.VIEW_URL
    const val BRIDGE_NAME = "AgimateHost"

    /**
     * Политика обёртки: только её собственный скрипт и стили и кадр вью с того же origin.
     * Наследования в вью нет — документ по `src` получает свой заголовок CSP из ответа.
     */
    val WRAPPER_CSP = viewWrapperCsp(ViewHostAddress.ORIGIN)

    fun build(template: String, token: String, background: String): String =
        buildViewWrapper(
            hostHtml = template,
            viewUrl = VIEW_URL,
            token = token,
            background = background,
        )
}
