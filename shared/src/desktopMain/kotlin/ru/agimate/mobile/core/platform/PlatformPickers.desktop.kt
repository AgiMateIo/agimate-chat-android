package ru.agimate.mobile.core.platform

import androidx.compose.runtime.Composable

/**
 * Временная реализация фазы 4: выбор файлов на desktop появится в фазе 5 (`JFileChooser`).
 * До тех пор запускалка ничего не делает.
 */
@Composable
actual fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit = {}

/**
 * Временная реализация фазы 4: камера на desktop появится в фазе 5. `null` — снимать нечем.
 */
@Composable
actual fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)? = null

/**
 * Временная реализация фазы 4: пушей на desktop нет (см. `PlatformCapabilities.Desktop.push`),
 * поэтому и разрешение спрашивать не у чего.
 */
@Composable
actual fun rememberNotificationPermission() = Unit

/**
 * Временная реализация фазы 4: общей памяти телефона на desktop нет, сохранение доступно всегда,
 * поэтому действие выполняется сразу.
 */
@Composable
actual fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit = { action -> action() }
