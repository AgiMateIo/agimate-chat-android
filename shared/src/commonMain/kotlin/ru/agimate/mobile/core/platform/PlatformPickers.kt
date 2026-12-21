package ru.agimate.mobile.core.platform

import androidx.compose.runtime.Composable

/**
 * Системный выбор файлов. Возвращает запускалку: она открывает выбор, а выбранные файлы
 * приходят в [onPicked] уже как [UploadSource], без платформенных адресов снаружи.
 */
@Composable
expect fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit

/**
 * Снимок камерой как вложение. `null` — снимать нечем: предлагать «сделать фото» не нужно.
 * Платформенный адрес кадра уезжает в [onPhoto] через [UploadSource].
 */
@Composable
expect fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)?

/**
 * Запрос разрешения на уведомления при входе в продукт, а не на старте приложения.
 *
 * Повторно за запуск не спрашивает: дальше ограничивает система.
 */
@Composable
expect fun rememberNotificationPermission()

/**
 * Пропуск к общей памяти телефона: обёртка решает, спросить ли разрешение перед [action],
 * и при отказе зовёт переданный [onDenied].
 */
@Composable
expect fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit
