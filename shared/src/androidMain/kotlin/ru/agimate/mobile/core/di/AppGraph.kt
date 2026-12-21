package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.core.platform.BrowserLauncher
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.platform.LocaleProvider
import ru.agimate.mobile.core.platform.MotionScale
import ru.agimate.mobile.core.push.AndroidAppVisibility
import ru.agimate.mobile.core.push.PushSync
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.core.ui.theme.ThemeController

/**
 * Граф зависимостей на всё приложение, собирается лениво в `AppHost`. [visibility] и
 * [pushSync] отданы наружу для жизни активности и подъёма пушей; [pushSync] — фабрика, а не значение,
 * чтобы граф не тянул токены входа при создании. [motionScale], [localeProvider], [themeController],
 * [timeFormat], [browserLauncher] и [externalActions] отданы шеллу для `CompositionLocalProvider`.
 * Платформенные зависимости приходят входом фабрики через `@Provides` и раскладываются по
 * провайдерам в [AndroidBindings].
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val visibility: AndroidAppVisibility
    val pushSync: () -> PushSync
    val motionScale: MotionScale
    val localeProvider: LocaleProvider
    val themeController: ThemeController
    val timeFormat: TimeFormat
    val browserLauncher: BrowserLauncher
    val externalActions: ExternalActions

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides deps: AndroidPlatformDeps): AppGraph
    }
}
