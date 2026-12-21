package ru.agimate.mobile.app

import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.PlatformCapabilities

/**
 * Платформенные зависимости, которые шелл передаёт в общий граф через `AppHost`.
 *
 * Общий код не знает, Android это или desktop: конфигурация сборки и объявленные возможности
 * платформы приходят сюда, а раскладываются по провайдерам платформенными `*Bindings`.
 */
interface PlatformDeps {
    val config: AppConfig
    val capabilities: PlatformCapabilities
}
