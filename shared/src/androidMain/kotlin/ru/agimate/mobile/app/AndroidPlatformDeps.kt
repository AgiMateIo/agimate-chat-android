package ru.agimate.mobile.app

import android.app.Activity
import android.app.Application
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.PlatformCapabilities

/**
 * Платформенные зависимости Android-цели: контекст приложения, конфигурация сборки и класс
 * активности, которую открывает уведомление. Шелл создаёт один экземпляр и передаёт его в AppHost;
 * дальше сервисы получают отсюда только то, что им нужно, через граф DI.
 */
class AndroidPlatformDeps(
    val application: Application,
    val config: AppConfig,
    val mainActivityClass: Class<out Activity>,
) {
    val capabilities: PlatformCapabilities = PlatformCapabilities.Android
}
