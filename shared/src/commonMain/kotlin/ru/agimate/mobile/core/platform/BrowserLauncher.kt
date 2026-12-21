package ru.agimate.mobile.core.platform

/**
 * Открыть адрес во внешнем браузере. Вход через провайдера идёт только туда: встроенный WebView
 * провайдеры отклоняют (`disallowed_useragent`).
 *
 * Цвета панели — светлой и тёмной темы — задаёт вызывающий, чтобы браузер не выбивался из
 * оформления приложения. `false` — браузер на устройстве не найден или запуск не удался.
 *
 * Временная Android-реализация — `CustomTabsBrowserLauncher` (Custom Tabs).
 */
interface BrowserLauncher {
    suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean
}
