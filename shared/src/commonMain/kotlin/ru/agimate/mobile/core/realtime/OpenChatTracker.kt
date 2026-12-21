package ru.agimate.mobile.core.realtime

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Какая переписка открыта прямо сейчас.
 *
 * Нужно уведомлениям: пуш об ответе в переписке, которую человек и так видит, — лишний. Экраны об
 * этом друг другу не расскажут: у чата и у канала уведомлений нет общей ViewModel.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
class OpenChatTracker @Inject constructor() {

    private val current = AtomicReference<String?>(null)

    val openSessionId: String? get() = current.load()

    fun open(sessionId: String) {
        current.store(sessionId)
    }

    fun close(sessionId: String) {
        current.compareAndSet(sessionId, null)
    }
}
