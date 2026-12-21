package ru.agimate.mobile.core.ui.locale

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * Android-реализация [LocalAppLocale].
 *
 * Локали приложения на Android 13+ хранит `LocaleManager`, а до 13 — device-protected настройки,
 * которые [AppLanguages] применяет в `attachBaseContext`. Но и там, и там выбор можно сменить в
 * настройках на ходу; композиция должна получить новую локаль сразу, не дожидаясь следующего
 * пересоздания, поэтому провайдер подменяет конфигурацию и контекст сам — по рецепту Compose
 * Multiplatform: `LocalConfiguration` для ресурсов Compose и `LocalContext` с ресурсами новой
 * `Configuration` для `stringResource`/`UiText.resolve`.
 *
 * `LocalContext` оборачивается в [ContextWrapper] поверх исходного контекста, а не подменяется
 * контекстом из `createConfigurationContext`: по цепочке `baseContext` владельцы вроде
 * `ActivityResultRegistryOwner` и `LocalActivity` находят активность, как и раньше. Контекст из
 * `createConfigurationContext` эту цепочку теряет, и `rememberLauncherForActivityResult` падает с
 * «No ActivityResultRegistryOwner was provided».
 *
 * `Locale.setDefault` обновляется здесь же: от глобальной локали JVM зависят форматтеры дат
 * платформы, которым конфигурация контекста не указ.
 */
actual object LocalAppLocale {
    actual val current: String @Composable get() = LocalConfiguration.current.locales[0].toLanguageTag()

    @Composable
    actual fun Provider(value: String?, content: @Composable () -> Unit) {
        val target = if (value == null) {
            Resources.getSystem().configuration.locales[0]
        } else {
            Locale.forLanguageTag(value.replace('_', '-'))
        }
        Locale.setDefault(target)

        val configuration = LocalConfiguration.current
        val localizedConfiguration = remember(configuration, target) {
            Configuration(configuration).apply { setLocale(target) }
        }
        val context = LocalContext.current
        val localizedContext = remember(context, localizedConfiguration) {
            LocalizedContext(context, localizedConfiguration)
        }
        CompositionLocalProvider(
            LocalConfiguration provides localizedConfiguration,
            LocalContext provides localizedContext,
        ) {
            content()
        }
    }
}

/**
 * Контекст с ресурсами в подменённой конфигурации, сохраняющий цепочку `baseContext` до активности.
 *
 * Строки и размеры Android берут через `getResources()`, поэтому достаточно подменить ресурсы;
 * запуск активностей и поиск владельцев (`ActivityResultRegistryOwner`, `LocalActivity`) идут по
 * `baseContext` к исходной активности.
 */
private class LocalizedContext(
    base: Context,
    configuration: Configuration,
) : ContextWrapper(base) {
    private val localized: Context = base.createConfigurationContext(configuration)

    override fun getResources(): Resources = localized.resources

    override fun getAssets(): AssetManager = localized.assets
}
