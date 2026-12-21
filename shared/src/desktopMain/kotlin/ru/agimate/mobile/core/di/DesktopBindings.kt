package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import ru.agimate.mobile.app.PlatformDeps
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Связывает вход графа [PlatformDeps], который шелл передаёт в `AppHost`, с конфигурацией сборки.
 *
 * Остальные платформенные контракты desktop поставляются `@ContributesBinding`-реализациями из
 * `desktopMain`; явные `@Provides` здесь нужны только там, где одного супертипа мало.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopBindings {
    @Provides
    fun appConfig(deps: PlatformDeps): AppConfig = deps.config
}
