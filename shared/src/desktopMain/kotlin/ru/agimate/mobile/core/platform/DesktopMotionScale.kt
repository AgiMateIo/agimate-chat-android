package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Desktop-реализация [MotionScale]: системный признак «уменьшить движение» не читается,
 * анимации включены.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject class DesktopMotionScale() : MotionScale {
    override val reducedMotion: Boolean = false
}
