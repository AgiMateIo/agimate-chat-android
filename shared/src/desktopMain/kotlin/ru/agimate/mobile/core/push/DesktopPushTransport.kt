package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Desktop-реализация [PushTransport]: пушей на desktop нет — это осознанное отсутствие функции
 * (`PlatformCapabilities.Desktop.push` ложно, пуши на desktop вне объёма). Транспорт ничего не
 * поднимает и токенов не знает.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopPushTransport @Inject constructor() : PushTransport {

    override val configured: Boolean = false

    override fun start(onMessage: (PushMessage) -> Unit, onToken: (provider: String, token: String) -> Unit) = Unit

    override suspend fun tokens(): Map<String, String> = emptyMap()

    override suspend fun dropTokens(tokens: Map<String, String>) = Unit
}
