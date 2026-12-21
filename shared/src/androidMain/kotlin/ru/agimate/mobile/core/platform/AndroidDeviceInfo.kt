package ru.agimate.mobile.core.platform

import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная Android-реализация [DeviceInfo] из `Build.MANUFACTURER` и `Build.MODEL`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidDeviceInfo @Inject constructor() : DeviceInfo {
    override val name: String
        get() = deviceNameFrom(Build.MANUFACTURER, Build.MODEL)
}
