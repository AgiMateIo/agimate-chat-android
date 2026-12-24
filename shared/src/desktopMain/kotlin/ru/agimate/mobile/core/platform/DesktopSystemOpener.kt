package ru.agimate.mobile.core.platform

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Открытие URI или файла системным приложением по умолчанию.
 *
 * Проверок безопасности здесь нет: вызывающий код обязан проверить адрес или файл до вызова.
 *
 * На Linux `java.awt.Desktop` опирается на распознанную AWT desktop-среду и на части окружений
 * (Wayland, KDE, минимальные установки) бросает `UnsupportedOperationException` или не находит
 * браузер. Поэтому на Linux сначала пробуются штатные `xdg-open` и `gio open`, а `Desktop`
 * остаётся запасным путём; на macOS и Windows используется только `Desktop`.
 */
internal object DesktopSystemOpener {
    private const val TAG = "DesktopOpen"
    private const val COMMAND_TIMEOUT_SECONDS = 3L
    private val logger = DesktopLogger()

    suspend fun browse(uri: URI): Boolean = open(
        desktop = { Desktop.getDesktop().browse(uri) },
        linuxCommands = linuxOpenCommands(uri.toString()),
    )

    suspend fun open(file: File): Boolean = open(
        desktop = { Desktop.getDesktop().open(file) },
        linuxCommands = linuxOpenCommands(file.absolutePath),
    )

    internal suspend fun open(
        desktop: () -> Unit,
        linuxCommands: List<List<String>>,
        isLinux: Boolean = isLinuxOs(),
        runCommand: (List<String>) -> Boolean = ::runCommand,
    ): Boolean = withContext(Dispatchers.IO) {
        if (isLinux) {
            if (linuxCommands.any(runCommand)) return@withContext true
            return@withContext runDesktop(desktop)
        }
        runDesktop(desktop)
    }

    private fun runDesktop(desktop: () -> Unit): Boolean = try {
        desktop()
        true
    } catch (throwable: Throwable) {
        // Исключение Desktop может содержать URI/путь в сообщении, поэтому печатаем только класс.
        logger.warn(TAG, "java.awt.Desktop не смог открыть объект: ${throwable::class.simpleName}")
        false
    }

    private fun linuxOpenCommands(target: String): List<List<String>> = listOf(
        listOf("xdg-open", target),
        listOf("gio", "open", target),
    )

    internal fun isLinuxOs(): Boolean =
        System.getProperty("os.name").lowercase().contains("linux")

    internal fun runCommand(command: List<String>): Boolean = try {
        val process = ProcessBuilder(command)
            .redirectInput(ProcessBuilder.Redirect.DISCARD)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        // xdg-open обычно завершается сразу после запуска браузера; если процесс ещё жив,
        // считаем, что приложение запустилось (браузер может работать долго).
        if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            true
        } else {
            val exit = process.exitValue()
            if (exit != 0) logger.warn(TAG, "${command.first()} завершился с кодом $exit")
            exit == 0
        }
    } catch (throwable: Throwable) {
        // Исключение ProcessBuilder содержит аргументы команды (URL/путь), поэтому логируем
        // только имя исполняемого файла и класс ошибки.
        logger.warn(TAG, "Не удалось запустить ${command.first()}: ${throwable::class.simpleName}")
        false
    }
}
