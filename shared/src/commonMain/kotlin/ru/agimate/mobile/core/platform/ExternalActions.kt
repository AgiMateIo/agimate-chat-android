package ru.agimate.mobile.core.platform

/**
 * Действия, которые приложение отдаёт системе: буфер обмена, «поделиться» и открытие ссылки.
 * Общий код зовёт их отсюда, а не держит `Intent` во ViewModel.
 *
 * [clipboardConfirmsItself] — система сама показывает подтверждение копирования (Android 13+), и
 * своё подтверждение поверх него было бы вторым подряд — и о том же самом.
 *
 * Временная Android-реализация — `AndroidExternalActions` (`ClipboardManager`, `Intent`).
 */
interface ExternalActions {
    val clipboardConfirmsItself: Boolean
    suspend fun copyText(text: String)
    suspend fun shareText(text: String)
    suspend fun openUrl(url: String): Boolean
}
