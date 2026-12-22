package ru.agimate.mobile.core.ui.locale

import androidx.compose.runtime.Composable
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

/**
 * Временная реализация [LocalAppLocale] до Task 2: без подмены локали.
 *
 * Язык интерфейса временно приходит из системных предпочтений, а [Provider] не меняет окружение
 * приложения (`AppleLanguages` и пересборка строк появятся в Task 2).
 */
actual object LocalAppLocale {
    actual val current: String @Composable get() =
        NSLocale.preferredLanguages.firstOrNull() as? String ?: "en"

    @Composable
    actual fun Provider(value: String?, content: @Composable () -> Unit) {
        content()
    }
}
