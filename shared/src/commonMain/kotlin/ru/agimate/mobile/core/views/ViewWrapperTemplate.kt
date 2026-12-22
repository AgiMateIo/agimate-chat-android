package ru.agimate.mobile.core.views

import ru.agimate.mobile.shared.generated.resources.Res

/**
 * Читает шаблон обёртки вью из Compose Resources.
 *
 * Шаблон один для всех платформ: на Android он раньше лежал в `assets`, но обёртка — не
 * платформенный ресурс, а общий контракт моста. Единственный источник — `files/views/host.html`,
 * который Compose Resources кладёт в оба бандла, поэтому Android и iOS не могут разойтись в
 * разметке или скрипте.
 */
suspend fun loadViewHostTemplate(): String =
    Res.readBytes("files/views/host.html").decodeToString()

/**
 * Подставляет в шаблон токен канала, цвет фона и адрес вью.
 *
 * HTML вью сюда не попадает: его отдаёт отдельный ответ на отдельном адресе, поэтому
 * подставить в обёртку чужую разметку структурно невозможно. Подстановка общая — ею пользуются и
 * Android-хост, и iOS-хост, чтобы контракт обёртки не разъехался между платформами.
 */
internal fun buildViewWrapper(
    hostHtml: String,
    viewUrl: String,
    token: String,
    background: String,
): String = hostHtml
    .replace("__TOKEN__", token)
    .replace("__BACKGROUND__", background)
    .replace("__VIEW_URL__", viewUrl)
