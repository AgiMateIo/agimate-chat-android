package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.UIKit.UIDevice

/**
 * iOS-реализация [DeviceInfo] из `UIDevice.currentDevice.name` (имя, которое человек дал телефону),
 * с запасным вариантом по модели, если имя пустое.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosDeviceInfo @Inject constructor() : DeviceInfo {
    override val name: String
        get() {
            val device = UIDevice.currentDevice
            val current = device.name.trim()
            if (current.isNotEmpty()) return deviceNameFrom("iPhone", current)
            val model = device.model.trim().ifBlank { "iPhone" }
            return deviceNameFrom("iPhone", model)
        }
}
