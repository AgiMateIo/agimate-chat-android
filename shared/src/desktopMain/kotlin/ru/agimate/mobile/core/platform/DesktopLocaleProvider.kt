package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.core.ui.locale.AppLanguage
import java.util.Locale

/**
 * Временная desktop-реализация фазы 4: [LocaleProvider] поверх [SettingsStore] и глобальной
 * локали процесса.
 *
 * Системная локаль запоминается в конструкторе, до первого `Locale.setDefault`: «как в системе»
 * обязано вернуть исходный язык, а не последний выбранный в приложении. Выбор хранится под теми
 * же именами `agimate.language`/`language`, что и на Android: файл настроек общий по контракту.
 *
 * У JVM нет конфигурации контекста, поэтому выбор применяется через `Locale.setDefault`, а
 * пересоздание экрана не требуется — [choose] всегда возвращает `false`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopLocaleProvider @Inject constructor(
    private val settings: SettingsStore,
) : LocaleProvider {

    private val systemLocale: Locale = Locale.getDefault()
    private val _selected = MutableStateFlow(readStored())

    override val selected: StateFlow<String?> = _selected.asStateFlow()

    override val preferredTag: String
        get() = _selected.value ?: Locale.getDefault().toLanguageTag()

    override val systemTags: List<String>
        get() = listOf(systemLocale.toLanguageTag())

    override fun choose(tag: String?): Boolean {
        val language = AppLanguage.of(tag)
        if (language.tag == null) {
            settings.remove(PREFS, KEY)
        } else {
            settings.putString(PREFS, KEY, language.tag)
        }
        apply(language)
        _selected.value = language.tag
        return false
    }

    override fun sync() {
        val stored = readStored()
        _selected.value = stored
        apply(AppLanguage.of(stored))
    }

    private fun readStored(): String? =
        AppLanguage.of(settings.getString(PREFS, KEY)).tag

    private fun apply(language: AppLanguage) {
        val target = language.tag?.let(Locale::forLanguageTag) ?: systemLocale
        Locale.setDefault(target)
    }

    private companion object {
        const val PREFS = "agimate.language"
        const val KEY = "language"
    }
}
