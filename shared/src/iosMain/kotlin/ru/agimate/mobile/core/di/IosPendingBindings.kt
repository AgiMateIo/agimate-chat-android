package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import ru.agimate.mobile.core.auth.AuthConfig
import ru.agimate.mobile.core.auth.OAuthRedirectConfig
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.platform.BrowserLauncher
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo

/**
 * Временные заглушки iOS-контрактов, которые появятся в Task 3/4.
 *
 * Только OAuth/браузер (`ASWebAuthenticationSession`, Task 3) и внешние действия/файлы
 * (`UIActivityViewController`/QuickLook/`IosFileStore`, Task 4). `FileCache` отдельно не
 * заглушается: его поставляет общий `FileBindings` из `FileStore`. После Task 4 файл не нужен.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object IosPendingBindings {

    /** Временная заглушка до Task 3: возврат браузерного входа по схеме `agimate://auth`. */
    @Provides
    @SingleIn(AppScope::class)
    fun oauthRedirectConfig(): OAuthRedirectConfig = object : OAuthRedirectConfig {
        override suspend fun openRound(): String = AuthConfig.schemeRedirect

        override fun closeRound() = Unit

        override val callbacks: Flow<String> = emptyFlow()

        override val acceptsLoopbackRedirects: Boolean = false
    }

    /** Временная заглушка до Task 3 (`ASWebAuthenticationSession`): браузер не открывается. */
    @Provides
    @SingleIn(AppScope::class)
    fun browserLauncher(): BrowserLauncher = object : BrowserLauncher {
        override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean =
            false
    }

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
