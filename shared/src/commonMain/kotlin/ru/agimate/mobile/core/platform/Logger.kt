package ru.agimate.mobile.core.platform

/**
 * Логи с тегом: общий код не знает, куда их писать — в Logcat, консоль или системный лог.
 *
 * Секреты и тела запросов сюда не попадают: маскирование — обязанность вызывающего.
 *
 * Временная Android-реализация — `LogcatLogger` (системный лог Android).
 */
interface Logger {
    fun debug(tag: String, message: String)
    fun warn(tag: String, message: String, throwable: Throwable? = null)
    fun error(tag: String, message: String, throwable: Throwable? = null)
}
