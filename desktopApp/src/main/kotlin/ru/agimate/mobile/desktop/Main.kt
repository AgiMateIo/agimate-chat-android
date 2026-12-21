package ru.agimate.mobile.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.app.DesktopPlatformDeps
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Точка входа desktop-приложения: собирает host с временными desktop-зависимостями и открывает
 * окно с общим корнем [AppHost.App].
 *
 * `NavigationEventDispatcherOwner` создаётся на корне окна: без него `NavigationBackHandler` в
 * общем коде бросает `IllegalStateException`. Родитель — `null`, потому что на desktop нет
 * внешнего хоста навигационных событий.
 */
fun main() = application {
    val host = remember { AppHost(DesktopPlatformDeps(desktopConfig())) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "AgiMate",
        state = rememberWindowState(size = DpSize(480.dp, 900.dp)),
    ) {
        val owner = rememberNavigationEventDispatcherOwner(parent = null)
        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
            host.App()
        }
    }
}

/**
 * Конфигурация desktop-приложения фазы 4.
 *
 * По умолчанию — продакшн: отладочный режим выключен, запросы идут на боевые backend и сайт,
 * подмена origin и небезопасный `http` запрещены. Dev-конфигурация (локальные
 * `http://localhost:8000` и `http://localhost:3000`, `debug = true`, `allowOriginOverride = true`)
 * включается только явно переменной окружения `AGIMATE_DEV=1`
 * (`AGIMATE_DEV=1 ./gradlew :desktopApp:run`). `-D` с клиента Gradle до форкнутой JVM `run` не
 * доходит, поэтому системное свойство не читается. Фаза 5 заменит её на сборочный конфиг и
 * упаковку приложения.
 */
private fun desktopConfig(): AppConfig {
    val dev = System.getenv("AGIMATE_DEV") == "1"
    return if (dev) {
        AppConfig(
            debug = true,
            apiOrigin = "http://localhost:8000",
            siteOrigin = "http://localhost:3000",
            allowOriginOverride = true,
            useAppLink = false,
            rustoreProjectId = "",
            appVersionName = "0.5.0",
        )
    } else {
        AppConfig(
            debug = false,
            apiOrigin = "https://api.agimate.io",
            siteOrigin = "https://www.agimate.io",
            allowOriginOverride = false,
            useAppLink = false,
            rustoreProjectId = "",
            appVersionName = "0.5.0",
        )
    }
}
