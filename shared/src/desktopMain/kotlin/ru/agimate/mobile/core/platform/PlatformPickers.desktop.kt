package ru.agimate.mobile.core.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.share.DesktopUploadSource
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.file_picker_title

/**
 * Отбирает из выбранных в `JFileChooser` путей только обычные не-симлинки.
 *
 * Выбор приходит извне, поэтому ошибка проверки или доступа файл пропускает.
 */
internal fun desktopPickSources(files: Array<File>): List<UploadSource> =
    files.mapNotNull { file ->
        val path = runCatching { file.toPath() }.getOrNull() ?: return@mapNotNull null
        val regular = runCatching {
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isSymbolicLink(path)
        }.getOrDefault(false)
        if (regular) runCatching { DesktopUploadSource(path) }.getOrNull() else null
    }

/**
 * Системный выбор файлов: открывает `JFileChooser` на EDT, чтобы диалог не блокировал поток
 * Compose. Проверка выбранных путей и определение mime/размера уходят на IO-диспетчер: на EDT
 * остаётся только диалог и доставка результата, иначе закрытие окна выбора подвисало бы на
 * файловых запросах. Результат передаётся в `onPicked`, только если после фильтрации что-то
 * осталось.
 */
@Composable
actual fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit {
    val title = stringResource(Res.string.file_picker_title)
    val latest = rememberUpdatedState(onPicked)
    val scope = rememberCoroutineScope()
    return remember(title, scope) {
        {
            SwingUtilities.invokeLater {
                val chooser = JFileChooser().apply {
                    dialogTitle = title
                    isMultiSelectionEnabled = true
                    fileSelectionMode = JFileChooser.FILES_ONLY
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val selected = chooser.selectedFiles
                    scope.launch {
                        val sources = withContext(Dispatchers.IO) { desktopPickSources(selected) }
                        if (sources.isNotEmpty()) {
                            SwingUtilities.invokeLater { latest.value(sources) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Камера на desktop не поддерживается (`PlatformCapabilities.Desktop.photoCapture = false`),
 * поэтому снимать нечем — `null`.
 */
@Composable
actual fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)? = null

/**
 * Пушей на desktop нет (`PlatformCapabilities.Desktop.push = false`), поэтому разрешение
 * спрашивать не у кого.
 */
@Composable
actual fun rememberNotificationPermission() = Unit

/**
 * Общей памяти телефона на desktop нет, сохранение доступно всегда — действие выполняется сразу.
 */
@Composable
actual fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit = { action -> action() }
