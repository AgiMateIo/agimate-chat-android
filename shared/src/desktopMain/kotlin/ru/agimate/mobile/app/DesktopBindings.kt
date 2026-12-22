package ru.agimate.mobile.app

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import ru.agimate.mobile.core.auth.LoopbackOAuthRedirectConfig
import ru.agimate.mobile.core.auth.OAuthRedirectConfig
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.Crypto
import ru.agimate.mobile.core.platform.DesktopNetworkMonitor
import ru.agimate.mobile.core.platform.DesktopPaths
import ru.agimate.mobile.core.platform.NetworkMonitor
import ru.agimate.mobile.core.platform.hasUsableNetworkInterface

/**
 * Связывает вход графа [PlatformDeps], который шелл передаёт в `AppHost`, с конфигурацией сборки,
 * и каталоги ОС, общие для desktop-хранилищ.
 *
 * Остальные платформенные контракты desktop поставляются `@ContributesBinding`-реализациями из
 * `desktopMain`; явные `@Provides` здесь нужны только там, где одного супертипа мало.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopBindings {
    @Provides
    fun appConfig(deps: PlatformDeps): AppConfig = deps.config

    @Provides
    @SingleIn(AppScope::class)
    fun desktopPaths(): DesktopPaths = DesktopPaths.forCurrentUser()

    @Provides
    @SingleIn(AppScope::class)
    fun oauthRedirectConfig(
        crypto: Crypto,
        @ApplicationScope scope: CoroutineScope,
    ): OAuthRedirectConfig = LoopbackOAuthRedirectConfig(crypto, scope)

    @Provides
    @SingleIn(AppScope::class)
    fun networkMonitor(@ApplicationScope scope: CoroutineScope): NetworkMonitor =
        DesktopNetworkMonitor(scope, ::hasUsableNetworkInterface)
}
