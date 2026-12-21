package ru.agimate.mobile

import android.app.Application
import android.content.Context
import ru.agimate.mobile.app.AndroidPlatformDeps
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.app.startAndroid
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.ui.locale.AppLanguages

/**
 * Тонкая Android-оболочка: собирает конфигурацию флейвора и платформенные зависимости, всё
 * остальное — граф DI, состояние корня и приём событий — живёт в общем [AppHost]; старт Android
 * (отладка WebView, видимость и пуши) — в его расширении [startAndroid].
 */
class AgiMateApplication : Application() {

    /**
     * Хост приложения. Ленив намеренно: инициализаторы свойств отрабатывают в конструкторе, до
     * `attachBaseContext`, когда контекст приложения ещё не подменён под выбранный язык, —
     * передавать его в [AppHost] и создавать граф DI в этот момент нельзя. Объект графа
     * создаётся при первом обращении к [AppHost.graph], но привязки в нём ленивые: `PushSync`
     * по-прежнему инстанцируется только вызовом `graph.pushSync()`. Конфигурация собирается
     * здесь, потому что BuildConfig живёт только в Android-шелле.
     */
    val host: AppHost by lazy {
        val config = AppConfig(
            debug = BuildConfig.DEBUG,
            apiOrigin = BuildConfig.API_ORIGIN,
            siteOrigin = BuildConfig.SITE_ORIGIN,
            allowOriginOverride = BuildConfig.ALLOW_ORIGIN_OVERRIDE,
            useAppLink = BuildConfig.USE_APP_LINK,
            rustoreProjectId = BuildConfig.RUSTORE_PROJECT_ID,
            appVersionName = BuildConfig.APP_VERSION_NAME,
        )
        AppHost(AndroidPlatformDeps(this, config, MainActivity::class.java))
    }

    /**
     * Выбранный язык до Android 13 приходится подставлять самим, и контексту приложения — тоже:
     * из него берёт строки уведомление, а оно рисуется, когда ни одного экрана может не быть.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguages.applyTo(base))
    }

    override fun onCreate() {
        super.onCreate()
        host.startAndroid()
    }
}
