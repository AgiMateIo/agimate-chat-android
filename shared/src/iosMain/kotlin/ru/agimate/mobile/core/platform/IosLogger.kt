package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.Foundation.NSLog

/**
 * iOS-реализация [Logger] поверх `NSLog`: строки с тегом и уровнем видны в консоли Xcode и
 * системном логе. Тела запросов и секреты сюда не приходят — маскирование на вызывающем;
 * фильтрация по `config.debug` тоже на вызывающих, как в `DesktopLogger`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosLogger @Inject constructor() : Logger {

    override fun debug(tag: String, message: String) {
        NSLog("%@", "[$tag] $message")
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        NSLog("%@", "[$tag] $message${throwableSuffix(throwable)}")
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        NSLog("%@", "[$tag] $message${throwableSuffix(throwable)}")
    }

    private fun throwableSuffix(throwable: Throwable?): String =
        throwable?.let { ": ${it.message ?: it.toString()}" }.orEmpty()
}
