package ru.agimate.mobile.core.platform

/**
 * Просит ли человек систему не анимировать интерфейс.
 *
 * Веб-аналог — `prefers-reduced-motion`; бренд-бук требует, чтобы длинные анимации попадали под
 * него всегда, а не по желанию автора экрана. Композиция читает признак один раз: настройка
 * меняется в системных настройках, то есть с уходом из приложения, а возврат пересоздаёт
 * активность.
 *
 * Временная Android-реализация — `AndroidMotionScale` (`Settings.Global.ANIMATOR_DURATION_SCALE`).
 */
interface MotionScale {
    val reducedMotion: Boolean
}
