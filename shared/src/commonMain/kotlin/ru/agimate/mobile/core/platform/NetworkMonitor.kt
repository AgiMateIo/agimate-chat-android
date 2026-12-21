package ru.agimate.mobile.core.platform

import kotlinx.coroutines.flow.SharedFlow

/**
 * Когда сеть появилась снова.
 *
 * Событие, а не состояние: повтор нужен именно на переход. Ждать полный интервал backoff, когда
 * связь уже вернулась, значит держать чат немым на ровном месте — а интервал к тому времени успевает
 * дорасти до минуты.
 *
 * Временная Android-реализация — `AndroidNetworkMonitor` (`ConnectivityManager`).
 */
interface NetworkMonitor {
    val becameAvailable: SharedFlow<Unit>
}
