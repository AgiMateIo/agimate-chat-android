package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

/**
 * iOS-реализация [MotionScale]: системный признак «уменьшить движение» из UIKit.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosMotionScale @Inject constructor() : MotionScale {
    override val reducedMotion: Boolean
        get() = UIAccessibilityIsReduceMotionEnabled()
}
