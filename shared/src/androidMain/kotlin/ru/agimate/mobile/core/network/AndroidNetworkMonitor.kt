package ru.agimate.mobile.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import ru.agimate.mobile.core.di.ApplicationContext
import ru.agimate.mobile.core.platform.NetworkMonitor

/**
 * Временная Android-реализация [NetworkMonitor] поверх `ConnectivityManager`.
 *
 * Событие, а не состояние: повтор нужен именно на переход. Ждать полный интервал backoff, когда
 * связь уже вернулась, значит держать чат немым на ровном месте — а интервал к тому времени успевает
 * дорасти до минуты.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidNetworkMonitor @Inject constructor(
    @param:ApplicationContext context: Context,
) : NetworkMonitor {
    private val _becameAvailable = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val becameAvailable: SharedFlow<Unit> = _becameAvailable.asSharedFlow()

    init {
        // Регистрация без снятия: монитор живёт столько же, сколько процесс. Отписываться негде и
        // незачем — система снимает колбэк вместе с процессом.
        runCatching {
            context.getSystemService(ConnectivityManager::class.java)
                ?.registerDefaultNetworkCallback(
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            _becameAvailable.tryEmit(Unit)
                        }
                    }
                )
        }
    }
}
