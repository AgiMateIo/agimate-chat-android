package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: [AppVisibility] всегда видима — пушей на desktop нет,
 * а свернуть окно на JVM нечем отследить до фазы 5.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopAppVisibility @Inject constructor() : AppVisibility {
    override val visible: Boolean = true
}
