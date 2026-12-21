package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.core.platform.MotionScale
import ru.agimate.mobile.core.push.AndroidAppVisibility
import ru.agimate.mobile.core.push.PushSync

/**
 * Граф зависимостей на всё приложение, собирается лениво в `AppHost`. [visibility] и
 * [pushSync] отданы наружу для жизни активности и подъёма пушей; [pushSync] — фабрика, а не значение,
 * чтобы граф не тянул токены входа при создании. [motionScale] отдана шеллу для
 * `CompositionLocalProvider`. Платформенные зависимости приходят входом фабрики через `@Provides`
 * и раскладываются по провайдерам в [AndroidBindings].
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val visibility: AndroidAppVisibility
    val pushSync: () -> PushSync
    val motionScale: MotionScale

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides deps: AndroidPlatformDeps): AppGraph
    }
}
