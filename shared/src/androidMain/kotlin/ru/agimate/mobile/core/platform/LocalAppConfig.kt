package ru.agimate.mobile.core.platform

import androidx.compose.runtime.staticCompositionLocalOf

/** Конфигурация сборки для композаблов; провайдится один раз в MainActivity из AppHost.config. */
val LocalAppConfig = staticCompositionLocalOf<AppConfig> {
    error("AppConfig не предоставлен: оберните экран в CompositionLocalProvider(LocalAppConfig provides …)")
}
