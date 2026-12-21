package ru.agimate.mobile.core.platform

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Возможности платформы для композаблов; провайдится один раз в корне приложения из
 * `AndroidPlatformDeps.capabilities` (на Android — в `MainActivity`).
 */
val LocalPlatformCapabilities = staticCompositionLocalOf<PlatformCapabilities> {
    error(
        "PlatformCapabilities не предоставлен: оберните экран в " +
            "CompositionLocalProvider(LocalPlatformCapabilities provides …)"
    )
}

/**
 * Внешний браузер для композаблов; провайдится один раз в корне приложения из графа
 * (`AppGraph.browserLauncher`).
 */
val LocalBrowserLauncher = staticCompositionLocalOf<BrowserLauncher> {
    error(
        "BrowserLauncher не предоставлен: оберните экран в " +
            "CompositionLocalProvider(LocalBrowserLauncher provides …)"
    )
}

/**
 * Внешние действия для композаблов; провайдится один раз в корне приложения из графа
 * (`AppGraph.externalActions`).
 */
val LocalExternalActions = staticCompositionLocalOf<ExternalActions> {
    error(
        "ExternalActions не предоставлен: оберните экран в " +
            "CompositionLocalProvider(LocalExternalActions provides …)"
    )
}
