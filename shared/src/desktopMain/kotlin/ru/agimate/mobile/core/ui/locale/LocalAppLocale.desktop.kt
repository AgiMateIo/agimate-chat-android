package ru.agimate.mobile.core.ui.locale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import java.util.Locale

/**
 * Системная локаль, запомненная до первого `Locale.setDefault`: «как в системе» на desktop должно
 * возвращать исходную локаль, а не последнюю выбранную в приложении.
 */
private val systemLocale: Locale = Locale.getDefault()

/**
 * Desktop-реализация [LocalAppLocale].
 *
 * У JVM нет конфигурации контекста, поэтому выбор применяется глобальной локалью процесса
 * (`Locale.setDefault`), а строки Compose Resources пересчитываются за счёт `key(value)`: без него
 * `stringResource` и `UiText.resolve` переиспользовали бы запомненный результат.
 */
actual object LocalAppLocale {
    actual val current: String @Composable get() = Locale.getDefault().toLanguageTag()

    @Composable
    actual fun Provider(value: String?, content: @Composable () -> Unit) {
        val target = if (value == null) systemLocale else Locale.forLanguageTag(value.replace('_', '-'))
        Locale.setDefault(target)
        key(value) {
            content()
        }
    }
}
