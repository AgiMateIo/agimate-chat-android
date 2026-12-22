package ru.agimate.mobile.app

import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.PlatformCapabilities

/**
 * Платформенные зависимости desktop-цели: конфигурация сборки и объявленные возможности платформы.
 */
class DesktopPlatformDeps(
    override val config: AppConfig,
    override val capabilities: PlatformCapabilities = PlatformCapabilities.Desktop,
) : PlatformDeps
