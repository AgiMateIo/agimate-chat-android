package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Desktop-реализация [NotificationPresenter]: системных уведомлений на desktop нет (пушей на
 * desktop не поднимаем), показ и снятие ничего не делают; разрешение считается выданным.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopNotificationPresenter @Inject constructor() : NotificationPresenter {

    override suspend fun ensureChannel() = Unit

    override suspend fun show(message: PushMessage) = Unit

    override fun cancel(sessionId: String) = Unit

    override fun cancelAll() = Unit

    override fun areNotificationsEnabled(): Boolean = true
}
