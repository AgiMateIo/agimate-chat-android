package ru.agimate.mobile.core.files

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import ru.agimate.mobile.core.platform.FileCache

/**
 * Связывает [FileCache] с хранилищем файлов: [FileStore] и так умеет стирать кэш при выходе, и
 * отдельная реализация кэша не нужна.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object FileBindings {
    @Provides
    fun fileCache(store: FileStore): FileCache = store
}
