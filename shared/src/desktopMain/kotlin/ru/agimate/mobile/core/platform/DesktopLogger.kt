package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Временная desktop-реализация фазы 4: [Logger] печатает строки с тегом и уровнем в консоль.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopLogger @Inject constructor() : Logger {

    override fun debug(tag: String, message: String) {
        println("D/$tag: $message")
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        System.err.println("W/$tag: $message")
        throwable?.printStackTrace()
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        System.err.println("E/$tag: $message")
        throwable?.printStackTrace()
    }
}
