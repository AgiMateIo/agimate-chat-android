package ru.agimate.mobile.core.platform

import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.di.ApplicationContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Временная Android-реализация [PlatformFormatters].
 *
 * Формат дат и системных единиц размера файла отданы Android: порядок дня и месяца, сокращения
 * месяцев и слова «МБ»/«MB» — часть перевода, и придумывать их самими нельзя.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidPlatformFormatters @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PlatformFormatters {

    /**
     * Локаль читается на каждый вызов, а не запоминается в конструкторе: она меняется на ходу —
     * настройками системы и выбором языка для одного приложения, — а форматтер, собранный
     * однажды, навсегда остался бы на языке, который был при запуске.
     */
    override val localeTag: String
        get() = Locale.getDefault().toLanguageTag()

    override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).timeOfDay.format(moment.toZonedDateTime(zoneId))

    override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).fullDate.format(moment.toZonedDateTime(zoneId))

    override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).dayAndMonth.format(moment.toZonedDateTime(zoneId))

    override fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    private fun Instant.toZonedDateTime(zoneId: String) =
        toJavaInstant().atZone(ZoneId.of(zoneId))

    /** Тройка форматтеров одной локали. Собирается заново, только когда локаль сменилась. */
    private class Formats(val locale: Locale) {
        val timeOfDay: DateTimeFormatter =
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        val fullDate: DateTimeFormatter =
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        val dayAndMonth: DateTimeFormatter =
            DateTimeFormatter.ofPattern(dayAndMonthPattern(locale), locale)
    }

    /**
     * Форматтеры пересобираются на смену локали, а не на каждую строку списка: их построение
     * заметно дороже самого форматирования, а перерисовок у ленты много.
     */
    @Volatile
    private var formats: Formats? = null

    private fun formats(localeTag: String): Formats {
        val locale = Locale.forLanguageTag(localeTag)
        val known = formats
        if (known != null && known.locale == locale) return known
        return Formats(locale).also { formats = it }
    }
}

/**
 * «День и месяц» так, как их пишут в этой локали: `12 авг.` против `Aug 12` — разница не в
 * названии месяца, а в порядке, и придумывать его самим нельзя.
 *
 * Порядок знает только система, и спрашивается он у Android. В юнит-тестах Android'а нет,
 * заглушка возвращает `null` — тогда берётся день-месяц: он верен для русского и читается как
 * британский для английского. Тесты проверяют разбор дат, а не типографику.
 */
private fun dayAndMonthPattern(locale: Locale): String =
    DateFormat.getBestDateTimePattern(locale, "dMMM")?.takeIf { it.isNotBlank() } ?: "d MMM"
