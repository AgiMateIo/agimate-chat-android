package ru.agimate.mobile.core.ui.locale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import platform.Foundation.NSArray
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.arrayWithObject
import platform.Foundation.preferredLanguages

private const val APPLE_LANGUAGES = "AppleLanguages"

private fun systemLocaleTag(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String)?.takeIf { it.isNotBlank() } ?: "en"

private val LocalCurrent = staticCompositionLocalOf { systemLocaleTag() }

/**
 * iOS-реализация [LocalAppLocale] по рецепту Compose Multiplatform: выбранный язык передаётся
 * UIKit/Foundation через `AppleLanguages` в стандартных `NSUserDefaults`, а Compose Resources
 * пересчитываются за счёт `key(value)`.
 *
 * `AppleLanguages` пишется/удаляется только в `remember(value)` — при смене выбора, а не на
 * каждую рекомпозицию. При `value == null` ключ удаляется и синхронизируется, и системный тег
 * читается заново в этот момент: после выбора языка `AppleLanguages` хранится между запусками,
 * поэтому тег, снятый на первой композиции, был бы уже выбранным языком, а не системным.
 * [remember] системного тега остаётся только запасным вариантом, если список пуст.
 */
actual object LocalAppLocale {
    actual val current: String @Composable get() = LocalCurrent.current

    @Composable
    actual fun Provider(value: String?, content: @Composable () -> Unit) {
        val rememberedSystemTag = remember { systemLocaleTag() }
        val tag = remember(value) {
            val defaults = NSUserDefaults.standardUserDefaults
            if (value == null) {
                defaults.removeObjectForKey(APPLE_LANGUAGES)
            } else {
                // Kotlin-List в ObjC-параметр Any? не мостится в plist-тип — нужен явный NSArray.
                defaults.setObject(NSArray.arrayWithObject(value), forKey = APPLE_LANGUAGES)
            }
            defaults.synchronize()
            if (value == null) systemLocaleTag().ifBlank { rememberedSystemTag } else value
        }
        CompositionLocalProvider(LocalCurrent provides tag) {
            key(value) {
                content()
            }
        }
    }
}
