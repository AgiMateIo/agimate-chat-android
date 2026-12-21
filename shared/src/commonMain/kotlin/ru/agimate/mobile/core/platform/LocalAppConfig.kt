package ru.agimate.mobile.core.platform

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Конфигурация сборки для композаблов; провайдится один раз в корне приложения из
 * `AppHost.config` (`App()`).
 */
val LocalAppConfig = staticCompositionLocalOf<AppConfig> {
    error("AppConfig не предоставлен: оберните экран в CompositionLocalProvider(LocalAppConfig provides …)")
}
