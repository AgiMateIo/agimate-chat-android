package ru.agimate.mobile.core.push

/**
 * Показ и снятие пуш-уведомлений.
 *
 * Интерфейс, а не класс: оркестрация пушей в [PushSync] и очистка при выходе в
 * [ru.agimate.mobile.data.session.SessionManager] проверяются тестами без Android.
 */
interface NotificationPresenter {
    suspend fun ensureChannel()
    suspend fun show(message: PushMessage)
    fun cancel(sessionId: String)
    fun cancelAll()

    /** Разрешены ли уведомления приложения в системе: человек может выключить их в настройках. */
    fun areNotificationsEnabled(): Boolean
}
