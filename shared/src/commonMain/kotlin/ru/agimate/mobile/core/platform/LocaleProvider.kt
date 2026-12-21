package ru.agimate.mobile.core.platform

import kotlinx.coroutines.flow.StateFlow

/**
 * Текущие языки устройства для заголовка `Accept-Language`, выбора строк и настроек языка.
 *
 * [preferredTag] — основной язык в формате BCP 47 (`ru`, `en-US`), [systemTags] — список языков
 * системы в порядке предпочтения. Оба значения читаются на каждый вызов: язык может смениться в
 * системных настройках или в настройках приложения на ходу.
 *
 * [selected] — выбранный в настройках приложения язык (`null` — «как в системе»); источник истины
 * на время жизни процесса. [choose] сохраняет и применяет выбор, а возвращает `true`, только когда
 * платформа не пересоздаёт экран сама (Android до 13). [sync] перечитывает выбор из системы: на
 * Android 13+ его могли сменить в системных настройках, пока приложение было в фоне.
 *
 * Временная Android-реализация — `AndroidLocaleProvider` (`Locale.getDefault()`, `LocaleList` и
 * `AppLanguages`).
 */
interface LocaleProvider {
    val preferredTag: String
    val systemTags: List<String>
    val selected: StateFlow<String?>
    fun choose(tag: String?): Boolean
    fun sync()
}
