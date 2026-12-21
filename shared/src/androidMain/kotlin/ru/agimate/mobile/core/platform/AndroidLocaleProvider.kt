package ru.agimate.mobile.core.platform

import android.os.LocaleList
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.Locale

/**
 * Временная Android-реализация [LocaleProvider]: язык по умолчанию и список языков системы.
 * Оба значения читаются на каждый вызов, чтобы смена языка подхватывалась без перезапуска.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidLocaleProvider @Inject constructor() : LocaleProvider {

    override val preferredTag: String
        get() = Locale.getDefault().toLanguageTag()

    override val systemTags: List<String>
        get() = LocaleList.getDefault().toLanguageTags().split(',')
}
