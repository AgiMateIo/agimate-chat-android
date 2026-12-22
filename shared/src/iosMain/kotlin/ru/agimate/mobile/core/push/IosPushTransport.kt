package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * iOS-реализация [PushTransport]: APNs в iOS v1 не подключён — это осознанное отсутствие функции
 * (`PlatformCapabilities.Ios.push` ложно). Транспорт ничего не поднимает и токенов не знает.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosPushTransport @Inject constructor() : PushTransport {

    override val configured: Boolean = false

    override fun start(onMessage: (PushMessage) -> Unit, onToken: (provider: String, token: String) -> Unit) = Unit

    override suspend fun tokens(): Map<String, String> = emptyMap()

    override suspend fun dropTokens(tokens: Map<String, String>) = Unit
}
