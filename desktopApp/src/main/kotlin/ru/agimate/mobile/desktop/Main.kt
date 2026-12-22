package ru.agimate.mobile.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.app.DesktopPlatformDeps
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.DesktopAppVisibility

/**
 * Точка входа desktop-приложения: собирает host с временными desktop-зависимостями и открывает
 * окно с общим корнем [AppHost.App].
 *
 * `NavigationEventDispatcherOwner` создаётся на корне окна: без него `NavigationBackHandler` в
 * общем коде бросает `IllegalStateException`. Родитель — `null`, потому что на desktop нет
 * внешнего хоста навигационных событий.
 *
 * Фокус окна синхронизирует [DesktopAppVisibility.visible] и возврат в приложение: потеря фокуса
 * делает приложение невидимым, а возврат фокуса после потери вызывает [AppHost.onAppResumed].
 * Первый фокус при старте — не возврат, поэтому `onAppResumed` на нём не вызывается.
 */
fun main() = application {
    val host = remember { AppHost(DesktopPlatformDeps(desktopConfig())) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "AgiMate",
        state = rememberWindowState(size = DpSize(480.dp, 900.dp)),
    ) {
        val owner = rememberNavigationEventDispatcherOwner(parent = null)

        // Иконка может отсутствовать в сборке (ресурс появляется в упаковочной задаче) — тогда
        // окно остаётся со стандартной иконкой платформы.
        LaunchedEffect(window) {
            MainResources.windowIcon()?.let { window.iconImage = it }
        }

        DisposableEffect(window, host) {
            window.minimumSize = Dimension(360, 600)
            var hadFocus = true
            val updateVisibility = { visible: Boolean ->
                (host.graph.visibility as? DesktopAppVisibility)?.visible = visible
            }
            val adapter = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent?) {
                    hadFocus = false
                    updateVisibility(false)
                }

                override fun windowGainedFocus(e: WindowEvent?) {
                    updateVisibility(true)
                    if (!hadFocus) {
                        hadFocus = true
                        host.onAppResumed()
                    }
                }
            }
            window.addWindowFocusListener(adapter)
            onDispose { window.removeWindowFocusListener(adapter) }
        }

        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
            host.App()
        }
    }
}

/** Ресурсы окна из jar приложения: класс-владелец задаёт загрузчик, видящий `src/main/resources`. */
private object MainResources {
    fun windowIcon(): BufferedImage? = runCatching {
        MainResources::class.java.getResourceAsStream("/agimate.png")?.use { ImageIO.read(it) }
    }.getOrNull()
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
