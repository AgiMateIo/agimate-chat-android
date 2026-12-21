package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Временная desktop-реализация фазы 4: [PlatformFormatters] на `java.time`.
 *
 * Форматы дат и времени берутся из `DateTimeFormatter` по локали; «день и месяц» — шаблоном
 * `d MMM`. Размер файла считается по основанию 1024 в единицах текущей локали и с её же
 * десятичным разделителем.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopPlatformFormatters @Inject constructor() : PlatformFormatters {

    /** Локаль читается на каждый вызов: она меняется на ходу вслед за выбором языка. */
    override val localeTag: String
        get() = Locale.getDefault().toLanguageTag()

    override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).timeOfDay.format(moment.toZonedDateTime(zoneId))

    override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).fullDate.format(moment.toZonedDateTime(zoneId))

    override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String =
        formats(localeTag).dayAndMonth.format(moment.toZonedDateTime(zoneId))

    override fun fileSize(bytes: Long): String {
        val locale = Locale.getDefault()
        val units = units(locale)
        if (bytes < KIB) return "$bytes ${units[0]}"
        val power = min(log10(bytes.toDouble()) / log10(KIB.toDouble()), (units.size - 1).toDouble()).toInt()
        val value = bytes / KIB.toDouble().pow(power)
        return String.format(locale, "%.1f %s", value, units[power])
    }

    private fun Instant.toZonedDateTime(zoneId: String) =
        toJavaInstant().atZone(ZoneId.of(zoneId))

    /** Тройка форматтеров одной локали. Собирается заново, только когда локаль сменилась. */
    private class Formats(val locale: Locale) {
        val timeOfDay: DateTimeFormatter =
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        val fullDate: DateTimeFormatter =
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        val dayAndMonth: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM", locale)
    }

    @Volatile
    private var formats: Formats? = null

    private fun formats(localeTag: String): Formats {
        val locale = Locale.forLanguageTag(localeTag.replace('_', '-'))
        val known = formats
        if (known != null && known.locale == locale) return known
        return Formats(locale).also { formats = it }
    }

    /** Единицы размера в локали: русские сокращения против английских, как в системе. */
    private fun units(locale: Locale): List<String> =
        if (locale.language == "ru") {
            listOf("Б", "КБ", "МБ", "ГБ")
        } else {
            listOf("B", "KB", "MB", "GB")
        }

    private companion object {
        const val KIB = 1024
    }
}
