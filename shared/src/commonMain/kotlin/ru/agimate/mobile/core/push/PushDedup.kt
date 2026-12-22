package ru.agimate.mobile.core.push

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Что уже показывали.
 *
 * Доставка at-least-once: одно и то же уведомление приходит дважды при повторе на бэкенде или
 * реплее. Одинаковый notification id не даёт второй строки в шторке, но система на повтор всё
 * равно звенит и всплывает — поэтому дубль отсекается до показа.
 *
 * Память процесса, а не хранилище: повтор приходит в пределах минут, а переживать перезапуск здесь
 * нечему — после него шторка всё равно пуста.
 */
@SingleIn(AppScope::class)
class PushDedup @Inject constructor() {

    private val lock = SynchronizedObject()

    private val order = ArrayDeque<String>()
    private val seen = mutableSetOf<String>()

    /** `true` — это сообщение видим впервые. Без идентификатора считаем новым: молчать хуже. */
    fun isNew(messageId: String?): Boolean {
        if (messageId == null) return true
        synchronized(lock) {
            if (!seen.add(messageId)) return false
            order.addLast(messageId)
            if (order.size > CAPACITY) {
                seen.remove(order.removeFirst())
            }
            return true
        }
    }

    private companion object {
        /** Хватает с запасом: столько уведомлений подряд не приходит даже в самой живой переписке. */
        const val CAPACITY = 64
    }
}
