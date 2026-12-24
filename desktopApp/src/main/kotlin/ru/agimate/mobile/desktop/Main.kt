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
import java.awt.Desktop
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.app.DesktopPlatformDeps
import ru.agimate.mobile.app.desktopAppConfig
import ru.agimate.mobile.core.platform.DesktopAppVisibility
import ru.agimate.mobile.core.platform.DesktopLogger
import ru.agimate.mobile.core.platform.Logger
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
 * композицию. После закрытия окна и снятия композиции runtime освобождается (`shutdown`) и
 * дожидается уборки CEF/кэша (`awaitShutdown`), после чего `exitProcess(0)` завершает процесс, не
 * дожидаясь 1–4 с остановки AWT-потоков. Если `shutdown` пришёл на EDT (например, `Cmd+Q`), он не
 * блокирует EDT, а ожидание и выход выполняет отдельный не-daemon поток — иначе инициализация CEF
 * не смогла бы доработать `invokeAndWait` и погаснуть.
 *
 * На macOS `Cmd+Q` и AppleScript `quit` по умолчанию завершают JVM в обход `finally` и
 * `runtime.shutdown()`: jcefmaven'овский shutdown hook пытается остановить CEF на EDT, не
 * успевает и оставляет временный кэш Chromium. Поэтому `QuitHandler` перехватывает выход и
 * направляет его в Compose `exitApplication`: окно закрывается, `application` возвращается на
 * главном потоке, и штатный `runtime.shutdown()` чистит CEF и кэш; `response.cancelQuit()`
 * отменяет системный выход до этого.
 */
fun main() {
    val logger = DesktopLogger()
    val quitAction = AtomicReference<(() -> Unit)?>(null)
    // Cmd+Q на macOS JCEF перехватывает своим client_app и зовёт CefAppHandler.onBeforeTerminate
    // в обход AWT QuitHandler: возвращаем true, чтобы не дать JCEF погасить себя на EDT, и
    // направляем выход в тот же Compose exitApplication, что и закрытие окна.
    val runtime = DesktopCefRuntime.create(
        logger,
        onBeforeTerminate = { requestQuit(quitAction) },
    )
    installQuitHandler(quitAction, logger)
    try {
        // exitProcessOnExit = false нужен, чтобы код после application выполнился после снятия
        // композиции; иначе Compose завершает процесс сразу при закрытии последнего окна.
        application(exitProcessOnExit = false) {
            DisposableEffect(Unit) {
                quitAction.set { exitApplication() }
                // Действие не сбрасываем при dispose: пока в finally идёт runtime.shutdown(),
                // повторный Cmd+Q/quit должен остаться перехваченным, а не уйти в performQuit()
                // или стандартный dispose() JCEF во время очистки кэша.
                onDispose {}
            }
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
    if (SwingUtilities.isEventDispatchThread()) {
        // shutdown() на EDT уже запустил остановку/уборку, но не ждёт её (инициализация CEF может
        // ждать EDT). Не выходим сразу: не-daemon поток дождётся очистки и завершит процесс, пока
        // EDT остаётся свободным для CEF. quitAction не сбрасываем до конца очистки, чтобы
        // повторный Cmd+Q/quit оставался перехваченным.
        Thread({
            try {
                runtime.awaitShutdown()
            } finally {
                quitAction.set(null)
                exitProcess(0)
            }
        }, EXIT_THREAD_NAME).apply {
            isDaemon = false
            start()
        }
        return
    }
    // Вне EDT shutdown() уже дождался уборки (или её таймаута); повторно не ждём.
    quitAction.set(null)
    exitProcess(0)
}

/**
 * Перехватывает системный выход macOS (`Cmd+Q`, AppleScript `quit`) и отдаёт его Compose
 * [exitApplication], чтобы закрытие окна прошло штатный путь `runtime.shutdown()`.
 *
 * Пока композиция не готова (действия выхода ещё нет), разрешаем системный выход как есть: CEF к
 * этому моменту не инициализирован, а его временного кэша ещё нет. Возвращает `true`, если
 * обработчик установлен.
 */
private fun installQuitHandler(
    quitAction: AtomicReference<(() -> Unit)?>,
    logger: Logger,
): Boolean {
    val osName = System.getProperty("os.name").orEmpty().lowercase()
    if (!osName.contains("mac") && !osName.contains("darwin")) return false
    return try {
        if (!Desktop.isDesktopSupported()) {
            logger.warn(TAG, "Desktop API не поддерживается: QuitHandler не установлен")
            false
        } else {
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                logger.warn(TAG, "APP_QUIT_HANDLER не поддерживается: QuitHandler не установлен")
                false
            } else {
                desktop.setQuitHandler { _, response ->
                    if (requestQuit(quitAction)) {
                        response.cancelQuit()
                    } else {
                        response.performQuit()
                    }
                }
                true
            }
        }
    } catch (throwable: Throwable) {
        logger.error(TAG, "Не удалось установить QuitHandler", throwable)
        false
    }
}

/**
 * Направляет системный выход в Compose [ApplicationScope.exitApplication] на EDT атомарно
 * захваченным действием. Возвращает `false`, если композиция ещё не готова (действия нет).
 */
private fun requestQuit(quitAction: AtomicReference<(() -> Unit)?>): Boolean {
    val action = quitAction.get() ?: return false
    SwingUtilities.invokeLater { action() }
    return true
}

private const val TAG = "DesktopQuit"
private const val EXIT_THREAD_NAME = "agimate-exit"

/** Ресурсы окна из jar приложения: класс-владелец задаёт загрузчик, видящий `src/main/resources`. */
private object MainResources {
    fun windowIcon(): BufferedImage? = runCatching {
        MainResources::class.java.getResourceAsStream("/agimate.png")?.use { ImageIO.read(it) }
    }.getOrNull()
}
