package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo

/**
 * Временные заглушки iOS-контрактов, которые появятся в Task 4.
 *
 * Только внешние действия и файлы (`UIActivityViewController`/QuickLook/`IosFileStore`, Task 4).
 * `FileCache` отдельно не заглушается: его поставляет общий `FileBindings` из `FileStore`. После
 * Task 4 файл не нужен.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object IosPendingBindings {

    /** Временная заглушка до Task 4 (`UIActivityViewController`/буфер обмена iOS). */
    @Provides
    @SingleIn(AppScope::class)
    fun externalActions(): ExternalActions = object : ExternalActions {
        override val clipboardConfirmsItself: Boolean = false

        override suspend fun copyText(text: String) = Unit

        override suspend fun shareText(text: String) = Unit

        override suspend fun openUrl(url: String): Boolean = false

        override suspend fun openFile(file: CachedFile, mime: String?) = Unit

        override suspend fun shareFile(file: CachedFile, mime: String?) = Unit
    }

    /** Временная заглушка до Task 4 (`IosFileStore`): кэш и сохранение не реализованы. */
    @Provides
    @SingleIn(AppScope::class)
    fun fileStore(): FileStore = object : FileStore {
        override suspend fun cache(file: RemoteFile): CachedFile =
            throw NotImplementedError("iOS FileStore.cache not implemented")

        override suspend fun save(file: RemoteFile): SavedTo =
            throw NotImplementedError("iOS FileStore.save not implemented")

        override fun clear() = Unit
    }
}
