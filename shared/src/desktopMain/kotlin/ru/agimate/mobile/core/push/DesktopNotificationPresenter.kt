package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: системных уведомлений на desktop пока нет, показ и снятие
 * ничего не делают; разрешение считается выданным.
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
