package ru.agimate.mobile.app

import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.IosAppVisibility
import ru.agimate.mobile.core.platform.PlatformCapabilities
import ru.agimate.mobile.core.realtime.IosRealtimeBridgeFactory

/**
 * Платформенные зависимости iOS-шелла для общего графа [ru.agimate.mobile.core.di.AppGraph].
 *
 * `visibility` создаётся здесь и передаётся графу через `IosBindings`, чтобы Swift-оболочка и
 * общий код смотрели на один и тот же экземпляр [IosAppVisibility].
 */
class IosPlatformDeps(
    override val config: AppConfig,
    val realtimeBridgeFactory: IosRealtimeBridgeFactory,
    val visibility: IosAppVisibility = IosAppVisibility(),
) : PlatformDeps {
    override val capabilities: PlatformCapabilities = PlatformCapabilities.Ios
}

/** Фабрика для Swift-оболочки: конфигурацию и версию задаёт сгенерированный Gradle IosBuildInfo. */
fun iosPlatformDeps(realtimeBridgeFactory: IosRealtimeBridgeFactory): IosPlatformDeps =
    IosPlatformDeps(iosAppConfig(IosBuildInfo.DEV, IosBuildInfo.VERSION_NAME), realtimeBridgeFactory)
