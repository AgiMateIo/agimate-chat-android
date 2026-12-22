package ru.agimate.mobile.core.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * Временная заглушка до Task 4: выбор файлов на iOS появится вместе с `UIDocumentPicker`.
 */
@Composable
actual fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit = remember { {} }

/**
 * Временная заглушка до Task 4: камера и фото на iOS появятся вместе с `UIImagePickerController`.
 * Пока снимать нечем — `null`.
 */
@Composable
actual fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)? = null

/**
 * Пушей на iOS v1 нет (`PlatformCapabilities.Ios.push = false`), поэтому разрешение спрашивать не
 * у кого. Реализация окончательная.
 */
@Composable
actual fun rememberNotificationPermission() = Unit

/**
 * Общего хранилища с отдельным разрешением на iOS нет: сохранение доступно всегда — действие
 * выполняется сразу. Реализация окончательная.
 */
@Composable
actual fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit = { action -> action() }
