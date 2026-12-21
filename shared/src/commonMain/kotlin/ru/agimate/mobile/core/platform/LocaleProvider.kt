package ru.agimate.mobile.core.platform

/**
 * Текущие языки устройства для заголовка `Accept-Language` и выбора строк.
 *
 * [preferredTag] — основной язык в формате BCP 47 (`ru`, `en-US`), [systemTags] — список языков
 * системы в порядке предпочтения. Оба значения читаются на каждый вызов: язык может смениться в
 * системных настройках или в настройках приложения на ходу.
 *
 * Временная Android-реализация — `AndroidLocaleProvider` (`Locale.getDefault()` и
 * `LocaleList.getDefault()`).
 */
interface LocaleProvider {
    val preferredTag: String
    val systemTags: List<String>
}
