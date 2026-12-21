package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Временная desktop-реализация фазы 4: [NetworkMonitor] без событий — сеть на desktop не
 * отслеживается до фазы 5.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopNetworkMonitor @Inject constructor() : NetworkMonitor {
    private val _becameAvailable = MutableSharedFlow<Unit>()
    override val becameAvailable: SharedFlow<Unit> = _becameAvailable
}
