@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_get_main_queue
import ru.agimate.mobile.core.di.ApplicationScope

/**
 * Чистая логика перехода сети offline → online, вынесенная из `NWPathMonitor` ради тестов.
 *
 * Первый статус — начальное состояние: сеть, доступная с самого старта, не повод для «сеть
 * вернулась». Возвращает `true` только на переходе `false → true`.
 */
internal class NetworkAvailabilityTracker {
    private var available: Boolean? = null

    fun onPath(available: Boolean): Boolean {
        val previous = this.available
        this.available = available
        return previous == false && available
    }
}

/**
 * iOS-реализация [NetworkMonitor] поверх `NWPathMonitor`.
 *
 * Обработчик `nw_path_monitor_set_update_handler` вызывается на главной очереди и сообщает статус
 * только на изменениях; переход в сеть эмитит в [becameAvailable], остальные — нет. `nw_path_monitor_t`
 * в Kotlin/Native — ARC-управляемый `NSObject`, поэтому `nw_release` не нужен: при отмене области
 * приложения монитор останавливается `nw_path_monitor_cancel`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosNetworkMonitor @Inject constructor(
    @param:ApplicationScope scope: CoroutineScope,
) : NetworkMonitor {

    private val _becameAvailable = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val becameAvailable: SharedFlow<Unit> = _becameAvailable.asSharedFlow()

    init {
        val monitor = nw_path_monitor_create()
        val tracker = NetworkAvailabilityTracker()
        nw_path_monitor_set_update_handler(monitor) { path ->
            val available = nw_path_get_status(path) == nw_path_status_satisfied
            if (tracker.onPath(available)) {
                _becameAvailable.tryEmit(Unit)
            }
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
        scope.launch {
            try {
                awaitCancellation()
            } finally {
                nw_path_monitor_cancel(monitor)
            }
        }
    }
}
