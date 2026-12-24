package ru.agimate.mobile.core.views

/**
 * Общие адреса доверенных документов хоста вью.
 *
 * Обёртка и вью отдаются с отдельного origin, а вью — с отдельного адреса в
 * `<iframe sandbox="allow-scripts">`. На iOS и desktop (CEF) origin задаёт собственная схема
 * `agimateview`; Android пользуется той же политикой обёртки, но со своим зарезервированным
 * `https://appassets.androidplatform.net`.
 *
 * `HOST` — ровно `views`, без поддоменов: origin сверяется равенством, а не префиксом, иначе
 * `agimateview://views.evil` прошёл бы как «свой».
 */
internal object ViewHostAddress {

    const val SCHEME = "agimateview"
    const val HOST = "views"
    const val ORIGIN = "$SCHEME://$HOST"
    const val URL = "$ORIGIN/host.html"
    const val VIEW_URL = "$ORIGIN/page.html"
}

/**
 * Политика обёртки: только её собственный скрипт и стили и кадр вью с [frameOrigin].
 *
 * Наследования в вью нет — документ по `src` получает свой заголовок CSP из ответа. Параметр
 * позволяет платформам с разным origin вью (iOS/desktop и Android) пользоваться одной строкой
 * политики, не расходясь с ней.
 */
internal fun viewWrapperCsp(frameOrigin: String): String =
    "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "frame-src $frameOrigin"
