package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * iOS-реализация [NotificationPresenter]: APNs в iOS v1 не подключён, показывать и снимать
 * системные уведомления нечего; разрешение считается выданным.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosNotificationPresenter @Inject constructor() : NotificationPresenter {

    override suspend fun ensureChannel() = Unit

    override suspend fun show(message: PushMessage) = Unit

    override fun cancel(sessionId: String) = Unit

    override fun cancelAll() = Unit

    override fun areNotificationsEnabled(): Boolean = true
}
