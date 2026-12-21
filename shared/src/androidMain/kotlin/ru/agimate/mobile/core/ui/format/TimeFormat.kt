package ru.agimate.mobile.core.ui.format

import android.text.format.DateFormat
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Время в списках и в ленте. Показываем в зоне устройства: сервер оперирует моментами, а человек —
 * своими часами.
 *
 * Язык берётся из [Locale.getDefault] в момент показа, а не при создании форматтеров: локаль
 * меняется на ходу — и настройками системы, и выбором языка для одного приложения на Android 13+, —
 * а форматтер, собранный однажды, навсегда остался бы на языке, который был при запуске.
 *
 * «Сегодня» и «вчера» словами — уже не форматирование, а перевод, поэтому наружу едет [UiText]:
 * дату эти функции знают, а языка не знают.
 */
object TimeFormat {

    /** Короткая метка для строки списка: сегодня — часы, вчера — словом, дальше — дата. */
    fun listStamp(
        moment: Instant?,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): UiText {
        val local = moment?.toJavaInstant()?.atZone(zone) ?: return uiText("")
        val date = local.toLocalDate()
        val formats = current()
        return when {
            date == today -> uiText(formats.timeOfDay.format(local))
            date == today.minusDays(1) -> uiText(Res.string.time_yesterday)
            date.year == today.year -> uiText(formats.dayAndMonth.format(local))
            else -> uiText(formats.fullDate.format(local))
        }
    }

    /** Время под сообщением в ленте. Здесь только часы — переводить нечего. */
    fun messageStamp(moment: Instant?, zone: ZoneId = ZoneId.systemDefault()): String =
        moment?.toJavaInstant()?.atZone(zone)?.let { current().timeOfDay.format(it) }.orEmpty()

    /** Разделитель дня в ленте сообщений. */
    fun daySeparator(
        moment: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): UiText {
        val local = moment.toJavaInstant().atZone(zone)
        val date = local.toLocalDate()
        val formats = current()
        return when {
            date == today -> uiText(Res.string.time_today)
            date == today.minusDays(1) -> uiText(Res.string.time_yesterday)
            date.year == today.year -> uiText(formats.dayAndMonth.format(local))
            else -> uiText(formats.fullDate.format(local))
        }
    }

    /** «Последний вход» в списке устройств. Прочерк — не текст, а знак, и он одинаков везде. */
    fun dateTime(moment: Instant?, zone: ZoneId = ZoneId.systemDefault()): String {
        val local: ZonedDateTime = moment?.toJavaInstant()?.atZone(zone) ?: return "—"
        val formats = current()
        return "${formats.dayAndMonth.format(local)}, ${formats.timeOfDay.format(local)}"
    }

    /**
     * Момент сброса квоты: локальное время и смещение зоны, а если он не сегодня — то ещё и дата
     * перед временем через запятую. Формат даты как в вебе: `10.12, 13:40 GMT+3` для русского,
     * `12/10, 13:40 GMT+3` для остальных.
     */
    fun resetMoment(
        moment: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
        locale: Locale = Locale.getDefault(),
    ): String {
        val local = moment.toJavaInstant().atZone(zone)
        val formats = momentFormats(locale, zone)
        val momentText = "${formats.timeOfDay.format(local)} ${gmtOffset(local.offset)}"
        return if (local.toLocalDate() == today) momentText
        else "${formats.resetDate.format(local)}, $momentText"
    }

    /**
     * Короткая метка для строк сессий, «Недавних» и шапки: сегодня — часы, в другой день —
     * `dd.MM HH:mm` для обеих локалей, как веб `formatDateTimeShort`.
     */
    fun shortDateTime(
        moment: Instant?,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
        locale: Locale = Locale.getDefault(),
    ): String {
        val local = moment?.toJavaInstant()?.atZone(zone) ?: return ""
        val formats = momentFormats(locale, zone)
        val time = formats.timeOfDay.format(local)
        return if (local.toLocalDate() == today) time
        else "${formats.shortDate.format(local)} $time"
    }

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

    private fun current(): Formats {
        val locale = Locale.getDefault()
        val known = formats
        if (known != null && known.locale == locale) return known
        return Formats(locale).also { formats = it }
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

    /**
     * Форматтеры для явных локали и зоны — отдельно от [current], потому что эти вызовы получают
     * локаль параметром, а не из [Locale.getDefault]. Кэш однопозиционный: строки сброса и сессий
     * на одном экране рисуются одной локалью.
     */
    private class MomentFormats(val locale: Locale, val zone: ZoneId) {
        val timeOfDay: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm", locale)
        val resetDate: DateTimeFormatter =
            DateTimeFormatter.ofPattern(
                if (locale.language == "ru") "dd.MM" else "MM/dd",
                locale,
            )
        val shortDate: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd.MM", locale)
    }

    @Volatile
    private var momentFormatsCache: MomentFormats? = null

    private fun momentFormats(locale: Locale, zone: ZoneId): MomentFormats {
        val known = momentFormatsCache
        if (known != null && known.locale == locale && known.zone == zone) return known
        return MomentFormats(locale, zone).also { momentFormatsCache = it }
    }

    /** Смещение в виде `GMT+3`, `GMT-5`, `GMT+5:30`, а для нуля — просто `GMT`. */
    private fun gmtOffset(offset: ZoneOffset): String {
        val totalSeconds = offset.totalSeconds
        if (totalSeconds == 0) return "GMT"
        val sign = if (totalSeconds < 0) "-" else "+"
        val absolute = abs(totalSeconds)
        val hours = absolute / SECONDS_PER_HOUR
        val minutes = (absolute % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        return if (minutes == 0) "GMT$sign$hours"
        else "GMT$sign$hours:${minutes.toString().padStart(2, '0')}"
    }

    private const val SECONDS_PER_HOUR = 3600
    private const val SECONDS_PER_MINUTE = 60
}
