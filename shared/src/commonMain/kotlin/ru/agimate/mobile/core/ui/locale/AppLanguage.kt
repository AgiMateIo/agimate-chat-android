package ru.agimate.mobile.core.ui.locale

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Язык интерфейса.
 *
 * Список совпадает с `localeFilters` в `androidApp/build.gradle.kts` и с папками `values-*`: предлагать
 * язык, которого нет в ресурсах, значит обещать перевод, которого не существует.
 *
 * Названия языков не переводятся — язык называет себя сам. Человеку, открывшему список на языке,
 * которого он не понимает, «Английский» не поможет, а `English` поможет.
 */
enum class AppLanguage(
    /** BCP 47. `null` — «как в системе»: своего выбора нет, решает телефон. */
    val tag: String?,
    val titleRes: StringResource,
) {
    System(null, Res.string.language_system),
    Russian("ru", Res.string.language_ru),
    English("en", Res.string.language_en);

    companion object {
        fun of(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag != null && it.tag == tag } ?: System
    }
}

/**
 * Текущая локаль интерфейса и её подмена для композиции.
 *
 * Нужна, чтобы общий код мог узнать выбранный язык без Android-контекста и чтобы композаблы
 * перечитались после смены языка: [current] возвращает тег BCP 47, а [Provider] применяет выбор
 * платформенным способом. Платформенные реализации — `LocalAppLocale.android.kt` и
 * `LocalAppLocale.desktop.kt`.
 */
expect object LocalAppLocale {
    /** Тег текущей локали интерфейса в формате BCP 47. Читается в композиции. */
    val current: String @Composable get

    /**
     * Применяет локаль на время жизни [content].
     *
     * [value] — тег BCP 47 из [AppLanguage.tag]; `null` означает «как в системе»: платформа
     * возвращает системную локаль, а не оставляет последнюю выбранную.
     */
    @Composable
    fun Provider(value: String?, content: @Composable () -> Unit)
}
