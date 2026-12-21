package ru.agimate.mobile.core.platform

import kotlin.time.Instant

/**
 * Платформенное форматирование дат, времени и размеров файлов для [ru.agimate.mobile.core.ui.format.TimeFormat].
 *
 * Формат дат и текста единиц измерения — перевод, а не арифметика: порядок месяца и дня и слова
 * «фев.»/«Feb» знает только платформа. Общий код передаёт сюда момент, зону и тег локали, а
 * платформа возвращает уже готовую строку.
 *
 * [localeTag] — динамический getter, а не снимок в поле: локаль меняется на ходу — настройками
 * системы и выбором языка для одного приложения, — и форматтер, запомненный однажды, навсегда
 * остался бы на языке, который был при запуске.
 *
 * Временная Android-реализация — `AndroidPlatformFormatters`.
 */
interface PlatformFormatters {
    /** Текущий тег локали процесса в формате BCP 47, читается на каждый вызов. */
    val localeTag: String

    /** Локальное время вида `13:40`. */
    fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String

    /** Дата в среднем формате локали: `10 дек. 2026 г.` против `Dec 10, 2026`. */
    fun fullDate(moment: Instant, zoneId: String, localeTag: String): String

    /** День и месяц в порядке, принятом в локали: `10 дек.` против `Dec 10`. */
    fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String

    /** Размер файла в единицах системы: `1,5 МБ` против `1.5 MB`. */
    fun fileSize(bytes: Long): String
}
