package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import ru.agimate.mobile.app.IosPlatformDeps
import ru.agimate.mobile.app.PlatformDeps
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.platform.IosKeyStore
import ru.agimate.mobile.core.platform.KeychainIosKeyStore
import ru.agimate.mobile.core.realtime.IosRealtimeTransport
import ru.agimate.mobile.core.realtime.RealtimeTransportFactory

/**
 * Связывает вход графа [PlatformDeps] с конфигурацией сборки и Swift-оболочкой iOS.
 *
 * Остальные платформенные контракты iOS поставляются `@ContributesBinding`-реализациями из
 * `iosMain`; явные `@Provides` здесь нужны только там, где одного супертипа мало.
 *
 * `AppVisibility` намеренно через `@Provides`: Swift-оболочка получает тот же экземпляр из
 * [IosPlatformDeps.visibility], что воткнут в граф, и обновляет его при входе в фон и возврате.
 * Для `IosKeyStore` тоже явный провайдер: `IosSecretCipher` зависит от интерфейса, а не от
 * конкретного `KeychainIosKeyStore`, и конструктор шифра не подставляет реализацию по умолчанию.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object IosBindings {
    @Provides
    fun appConfig(deps: PlatformDeps): AppConfig = deps.config

    @Provides
    fun realtimeTransportFactory(
        deps: PlatformDeps,
        @ApplicationScope scope: CoroutineScope,
    ): RealtimeTransportFactory = RealtimeTransportFactory {
        IosRealtimeTransport((deps as IosPlatformDeps).realtimeBridgeFactory.create(), scope)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun appVisibility(deps: PlatformDeps): AppVisibility = (deps as IosPlatformDeps).visibility

    @Provides
    @SingleIn(AppScope::class)
    fun iosKeyStore(): IosKeyStore = KeychainIosKeyStore()
}
