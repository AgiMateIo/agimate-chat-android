package ru.agimate.mobile.feature.chat

/** Метка источника в адресе тарифов: по ней веб отличает переход из квоты чата. */
const val PLANS_FROM = "chat_quota"

/**
 * Язык страницы тарифов: сайт отдаёт только русскую и английскую версии и требует префикс всегда.
 * Русский узнаётся по языковому подтегу (`ru`, `ru-RU`), всё остальное ведёт на английскую.
 */
fun plansLanguageCode(tag: String?): String {
    val language = tag?.trim()
        ?.substringBefore('-')
        ?.substringBefore('_')
        ?.lowercase()
    return if (language == "ru") "ru" else "en"
}

/** Адрес страницы тарифов: `<SITE_ORIGIN>/<ru|en>/plans?from=chat_quota`. */
fun plansUrl(siteOrigin: String, language: String): String =
    siteOrigin.trimEnd('/') + "/" + plansLanguageCode(language) + "/plans?from=" + PLANS_FROM
