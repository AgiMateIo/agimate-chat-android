package ru.agimate.mobile.core.di

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import ru.agimate.mobile.core.push.AppVisibility
import ru.agimate.mobile.core.push.PushSync

@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val visibility: AppVisibility
    val pushSync: () -> PushSync

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides application: Application): AppGraph
    }
}
