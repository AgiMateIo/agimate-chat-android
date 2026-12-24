package ru.agimate.mobile.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.app.DesktopPlatformDeps
import ru.agimate.mobile.app.desktopAppConfig
import ru.agimate.mobile.core.platform.DesktopAppVisibility
import ru.agimate.mobile.core.platform.DesktopLogger
import ru.agimate.mobile.core.views.DesktopCefRuntime
import ru.agimate.mobile.core.views.LocalDesktopCefRuntime

/**
 * Точка входа desktop-приложения: собирает host с desktop-зависимостями и открывает окно с общим
 * корнем [AppHost.App].
 *
 * `NavigationEventDispatcherOwner` создаётся на корне окна: без него `NavigationBackHandler` в
 * общем коде бросает `IllegalStateException`. Родитель — `null`, потому что на desktop нет
 * внешнего хоста навигационных событий.
 *
 * Фокус окна синхронизирует [DesktopAppVisibility.visible] и возврат в приложение: потеря фокуса
 * делает приложение невидимым, а возврат фокуса после потери вызывает [AppHost.onAppResumed].
 * Первый фокус при старте — не возврат, поэтому `onAppResumed` на нём не вызывается. Видимость
 * выставляется по фактическому фокусу и при старте, чтобы окно, открытое без фокуса, не считалось
 * видимым до первого `windowLostFocus`. `onAppResumed` читает настройки с диска и уходит на
 * IO-диспетчер, а не выполняется на EDT.
 *
 * Конфигурация выбирается при сборке и приходит из генерируемого [BuildInfo]: по умолчанию —
 * продакшн, dev-режим включается флагом сборки `AGIMATE_DEV=1` или `-PagimateDev=true`
 * (`AGIMATE_DEV=1 ./gradlew :desktopApp:run`). В рантайме переменная окружения не читается.
 *
 * Движок вью (CEF) живёт в [DesktopCefRuntime] и инициализируется лениво — только при первом
 * открытии вью, не при старте окна. `LocalDesktopCefRuntime` отдаёт его desktop-хосту через
 * композицию. После закрытия окна и снятия композиции runtime освобождается (`shutdown`), а
 * `exitProcess(0)` завершает процесс, не дожидаясь 1–4 с остановки AWT-потоков.
 */
fun main() {
    val runtime = DesktopCefRuntime.create(DesktopLogger())
    try {
        // exitProcessOnExit = false нужен, чтобы код после application выполнился после снятия
        // композиции; иначе Compose завершает процесс сразу при закрытии последнего окна.
        application(exitProcessOnExit = false) {
            val host = remember {
                AppHost(DesktopPlatformDeps(desktopAppConfig(BuildInfo.DEV, BuildInfo.VERSION_NAME)))
            }
            Window(
                onCloseRequest = ::exitApplication,
                title = "AgiMate",
                // 1100dp ширины — выше порога двухпанельной раскладки (840dp), чтобы desktop
                // открывался сразу со списком агентов слева и заглушкой диалога справа.
                state = rememberWindowState(size = DpSize(1100.dp, 760.dp)),
            ) {
                val owner = rememberNavigationEventDispatcherOwner(parent = null)
                val appScope = rememberCoroutineScope()

                // `/agimate.png` лежит в `src/main/resources` и всегда попадает в jar; runCatching
                // страхует от сбоя чтения — тогда окно остаётся со стандартной иконкой платформы.
                // Декодирование PNG не на EDT: LaunchedEffect возвращается на UI-диспетчер после IO.
                LaunchedEffect(window) {
                    val icon = withContext(Dispatchers.IO) { MainResources.windowIcon() }
                    if (icon != null) window.iconImage = icon
                }

                DisposableEffect(window, host, appScope) {
                    // Минимум ниже порога 840dp намеренно: сжатие окна возвращает однопанельный
                    // поток «список → чат», а не ломает раскладку.
                    window.minimumSize = Dimension(360, 600)
                    var lostFocus = false
                    val updateVisibility = { visible: Boolean ->
                        (host.graph.visibility as? DesktopAppVisibility)?.visible = visible
                    }
                    updateVisibility(window.isFocused)
                    val adapter = object : WindowAdapter() {
                        override fun windowLostFocus(e: WindowEvent?) {
                            lostFocus = true
                            updateVisibility(false)
                        }

                        override fun windowGainedFocus(e: WindowEvent?) {
                            updateVisibility(true)
                            if (lostFocus) {
                                lostFocus = false
                                appScope.launch(Dispatchers.IO) { host.onAppResumed() }
                            }
                        }
                    }
                    window.addWindowFocusListener(adapter)
                    onDispose { window.removeWindowFocusListener(adapter) }
                }

                CompositionLocalProvider(
                    LocalNavigationEventDispatcherOwner provides owner,
                    LocalDesktopCefRuntime provides runtime,
                ) {
                    host.App()
                }
            }
        }
    } finally {
        runtime.shutdown()
    }
    exitProcess(0)
}

/** Ресурсы окна из jar приложения: класс-владелец задаёт загрузчик, видящий `src/main/resources`. */
private object MainResources {
    fun windowIcon(): BufferedImage? = runCatching {
        MainResources::class.java.getResourceAsStream("/agimate.png")?.use { ImageIO.read(it) }
    }.getOrNull()
}
