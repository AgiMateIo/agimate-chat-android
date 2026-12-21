package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: [DeviceInfo] из названия ОС (`os.name`).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopDeviceInfo @Inject constructor() : DeviceInfo {
    override val name: String
        get() = deviceNameFrom("Desktop", System.getProperty("os.name"))
}
