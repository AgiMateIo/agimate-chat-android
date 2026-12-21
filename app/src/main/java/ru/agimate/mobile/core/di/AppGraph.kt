package ru.agimate.mobile.core.di

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import ru.agimate.mobile.core.push.AppVisibility
import ru.agimate.mobile.core.push.PushSync

/**
 * Граф зависимостей на всё приложение, собирается лениво в `AgiMateApp`. [visibility] и [pushSync]
 * отданы наружу для жизни активности и подъёма пушей; [pushSync] — фабрика, а не значение, чтобы
 * граф не тянул токены входа при создании. [Application] приходит входом фабрики через `@Provides`
 * и связывается с [ApplicationContext] в [AndroidBindings].
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val visibility: AppVisibility
    val pushSync: () -> PushSync

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides application: Application): AppGraph
    }
}
