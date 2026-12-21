package ru.agimate.mobile.core.platform

import android.content.Context
import android.os.LocaleList
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.core.di.ApplicationContext
import ru.agimate.mobile.core.ui.locale.AppLanguage
import ru.agimate.mobile.core.ui.locale.AppLanguages
import java.util.Locale

/**
 * Временная Android-реализация [LocaleProvider]: язык по умолчанию и список языков системы.
 * Оба значения читаются на каждый вызов, чтобы смена языка подхватывалась без перезапуска.
 *
 * Выбор приложения хранит и применяет [AppLanguages]: на Android 13+ это `LocaleManager`, до 13 —
 * device-protected настройки и подмена конфигурации. Провайдер только держит выбранный тег в
 * [selected], чтобы композиция и `Accept-Language` видели его без обращения к системе на каждый кадр.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidLocaleProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : LocaleProvider {

    private val _selected = MutableStateFlow(AppLanguages.current(context).tag)

    override val selected: StateFlow<String?> = _selected.asStateFlow()

    override val preferredTag: String
        get() = Locale.getDefault().toLanguageTag()

    override val systemTags: List<String>
        get() = LocaleList.getDefault().toLanguageTags().split(',')

    override fun choose(tag: String?): Boolean {
        val language = AppLanguage.of(tag)
        val needsRecreate = AppLanguages.choose(context, language)
        _selected.value = language.tag
        return needsRecreate
    }

    override fun sync() {
        _selected.value = AppLanguages.current(context).tag
    }
}
