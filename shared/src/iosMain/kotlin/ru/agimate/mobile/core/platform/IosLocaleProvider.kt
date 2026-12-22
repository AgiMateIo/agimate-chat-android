package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.Foundation.NSArray
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.arrayWithObject
import platform.Foundation.preferredLanguages
import ru.agimate.mobile.core.ui.locale.AppLanguage

/**
 * iOS-реализация [LocaleProvider] поверх [SettingsStore] и `AppleLanguages` в стандартных
 * `NSUserDefaults`.
 *
 * Выбор хранится под теми же именами `agimate.language`/`language`, что и на других платформах:
 * файл настроек общий по контракту. Применение языка для iOS — запись `AppleLanguages`
 * (`listOf(tag)`), откат «как в системе» — удаление ключа; `UIKit` сам перерисует Compose через
 * `LocalAppLocale.Provider`/`key`, поэтому [choose] всегда возвращает `false`.
 *
 * Системный язык читается динамически, а не кешируется на старте: после выбора язык хранится в
 * `AppleLanguages`, поэтому при следующем запуске `preferredLanguages` уже равен выбранному, и
 * кеш выдал бы его за системный. «Как в системе» удаляет ключ и синхронизирует домен, после чего
 * `preferredLanguages` снова отражает системный язык.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosLocaleProvider @Inject constructor(
    private val settings: SettingsStore,
) : LocaleProvider {

    private val _selected = MutableStateFlow(readStored())

    override val selected: StateFlow<String?> = _selected.asStateFlow()

    override val preferredTag: String
        get() = _selected.value ?: currentPreferredLanguage()

    override val systemTags: List<String>
        get() = NSLocale.preferredLanguages.mapNotNull { it as? String }

    override fun choose(tag: String?): Boolean {
        val language = AppLanguage.of(tag)
        if (language.tag == null) {
            settings.remove(PREFS, KEY)
        } else {
            settings.putString(PREFS, KEY, language.tag)
        }
        applyAppleLanguages(language.tag)
        _selected.value = language.tag
        return false
    }

    override fun sync() {
        val stored = readStored()
        applyAppleLanguages(stored)
        _selected.value = stored
    }

    private fun readStored(): String? =
        AppLanguage.of(settings.getString(PREFS, KEY)).tag

    private fun applyAppleLanguages(tag: String?) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (tag == null) {
            defaults.removeObjectForKey(APPLE_LANGUAGES)
        } else {
            // NSUserDefaults принимает только plist-типы: Kotlin-List в ObjC-параметр Any? не
            // мостится, поэтому массив создаётся явно как NSArray.
            defaults.setObject(NSArray.arrayWithObject(tag), forKey = APPLE_LANGUAGES)
        }
        defaults.synchronize()
    }

    private fun currentPreferredLanguage(): String =
        (NSLocale.preferredLanguages.firstOrNull() as? String)?.takeIf { it.isNotBlank() } ?: "en"

    private companion object {
        const val PREFS = "agimate.language"
        const val KEY = "language"
        const val APPLE_LANGUAGES = "AppleLanguages"
    }
}
