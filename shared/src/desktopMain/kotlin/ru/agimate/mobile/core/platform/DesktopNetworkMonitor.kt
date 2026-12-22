package ru.agimate.mobile.core.platform

import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Desktop-реализация [NetworkMonitor]: опрашивает [probe] с шагом [pollMillis] и эмитит
 * [becameAvailable] только на переходе «было offline → стало online».
 *
 * JVM не даёт платформенного события смены сети без отдельной библиотеки, поэтому опрос — самый
 * дешёвый способ поймать возврат связи раньше, чем истечёт backoff realtime-клиента. Ошибка
 * [probe] считается offline: исключение не должно ронять фоновую корутину монитора.
 *
 * Привязка к графу — в `DesktopBindings` через `@Provides`, поэтому у класса нет
 * `@SingleIn`/`@ContributesBinding`/`@Inject`.
 */
class DesktopNetworkMonitor(
    scope: CoroutineScope,
    private val probe: () -> Boolean,
    private val pollMillis: Long = POLL_INTERVAL_MS,
) : NetworkMonitor {
    private val _becameAvailable = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val becameAvailable: SharedFlow<Unit> = _becameAvailable.asSharedFlow()

    init {
        scope.launch {
            var available = probeSafely()
            while (isActive) {
                delay(pollMillis)
                val now = probeSafely()
                if (now && !available) _becameAvailable.emit(Unit)
                available = now
            }
        }
    }

    private fun probeSafely(): Boolean = runCatching { probe() }.getOrDefault(false)
}

internal const val POLL_INTERVAL_MS = 5_000L

/**
 * Есть ли на машине поднятый не-loopback интерфейс с хотя бы одним не-loopback адресом.
 *
 * Перебор интерфейсов и адресов может бросить `SocketException` (интерфейс исчез между
 * вызовами), поэтому все обращения к `NetworkInterface` завёрнуты в [runCatching]: в сомнительной
 * ситуации считаем сеть недоступной.
 */
internal fun hasUsableNetworkInterface(): Boolean = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList()?.any { iface ->
        iface.isUp && !iface.isLoopback && iface.inetAddresses.toList().any { addr ->
            !addr.isLoopbackAddress
        }
    } ?: false
}.getOrDefault(false)
