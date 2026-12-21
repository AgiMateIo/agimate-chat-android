package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: системного признака «уменьшить движение» пока нет,
 * анимации включены.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopMotionScale @Inject constructor() : MotionScale {
    override val reducedMotion: Boolean = false
}
