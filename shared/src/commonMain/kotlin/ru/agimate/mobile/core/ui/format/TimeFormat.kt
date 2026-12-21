package ru.agimate.mobile.core.ui.format

import androidx.compose.runtime.staticCompositionLocalOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import ru.agimate.mobile.core.platform.PlatformFormatters
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.*
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Время в списках и в ленте. Показываем в зоне устройства: сервер оперирует моментами, а человек —
 * своими часами.
 *
 * Язык берётся у [PlatformFormatters.localeTag] в момент показа, а не при создании форматтеров:
 * локаль меняется на ходу — и настройками системы, и выбором языка для одного приложения на
 * Android 13+, — а форматтер, собранный однажды, навсегда остался бы на языке, который был при
 * запуске.
 *
 * «Сегодня» и «вчера» словами — уже не форматирование, а перевод, поэтому наружу едет [UiText]:
 * дату эти функции знают, а языка не знают.
 *
 * Даты и смещения считаются общими средствами kotlinx-datetime; как именно выглядит дата в локали,
 * спрашивается у платформы через [PlatformFormatters].
 */
@SingleIn(AppScope::class)
class TimeFormat @Inject constructor(
    private val formatters: PlatformFormatters,
) {

    /** Короткая метка для строки списка: сегодня — часы, вчера — словом, дальше — дата. */
    fun listStamp(
        moment: Instant?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        today: LocalDate = Clock.System.now().toLocalDateTime(zone).date,
    ): UiText {
        val local = moment?.toLocalDateTime(zone) ?: return uiText("")
        val date = local.date
        val localeTag = formatters.localeTag
        return when {
            date == today -> uiText(formatters.timeOfDay(moment, zone.id, localeTag))
            date == today.minus(1, DateTimeUnit.DAY) -> uiText(Res.string.time_yesterday)
            date.year == today.year -> uiText(formatters.dayAndMonth(moment, zone.id, localeTag))
            else -> uiText(formatters.fullDate(moment, zone.id, localeTag))
        }
    }

    /** Время под сообщением в ленте. Здесь только часы — переводить нечего. */
    fun messageStamp(
        moment: Instant?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = moment?.let { formatters.timeOfDay(it, zone.id, formatters.localeTag) }.orEmpty()

    /** Разделитель дня в ленте сообщений. */
    fun daySeparator(
        moment: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        today: LocalDate = Clock.System.now().toLocalDateTime(zone).date,
    ): UiText {
        val local = moment.toLocalDateTime(zone)
        val date = local.date
        val localeTag = formatters.localeTag
        return when {
            date == today -> uiText(Res.string.time_today)
            date == today.minus(1, DateTimeUnit.DAY) -> uiText(Res.string.time_yesterday)
            date.year == today.year -> uiText(formatters.dayAndMonth(moment, zone.id, localeTag))
            else -> uiText(formatters.fullDate(moment, zone.id, localeTag))
        }
    }

    /** «Последний вход» в списке устройств. Прочерк — не текст, а знак, и он одинаков везде. */
    fun dateTime(
        moment: Instant?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        if (moment == null) return "—"
        val localeTag = formatters.localeTag
        return "${formatters.dayAndMonth(moment, zone.id, localeTag)}, " +
            formatters.timeOfDay(moment, zone.id, localeTag)
    }

    /**
     * Момент сброса квоты: локальное время и смещение зоны, а если он не сегодня — то ещё и дата
     * перед временем через запятую. Формат даты как в вебе: `10.12, 13:40 GMT+3` для русского,
     * `12/10, 13:40 GMT+3` для остальных.
     */
    fun resetMoment(
        moment: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        today: LocalDate = Clock.System.now().toLocalDateTime(zone).date,
        localeTag: String = formatters.localeTag,
    ): String {
        val local = moment.toLocalDateTime(zone)
        val momentText = "${local.hourMinute()} ${gmtOffset(zone.offsetAt(moment))}"
        return if (local.date == today) momentText
        else "${resetDate(local.date, localeTag)}, $momentText"
    }

    /**
     * Короткая метка для строк сессий, «Недавних» и шапки: сегодня — часы, в другой день —
     * `dd.MM HH:mm` для обеих локалей, как веб `formatDateTimeShort`.
     */
    fun shortDateTime(
        moment: Instant?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        today: LocalDate = Clock.System.now().toLocalDateTime(zone).date,
        localeTag: String = formatters.localeTag,
    ): String {
        val local = moment?.toLocalDateTime(zone) ?: return ""
        val time = local.hourMinute()
        return if (local.date == today) time
        else "${shortDate(local.date)} $time"
    }

    /** Размер файла форматирует платформа: единицы измерения — тоже перевод. */
    fun fileSize(bytes: Long): String = formatters.fileSize(bytes)

    /**
     * Дата сброса квоты по языковому подтегу, а не по полному тегу: `ru` и `ru-RU` — один язык, и
     * формат `dd.MM` у них общий.
     */
    private fun resetDate(date: LocalDate, localeTag: String): String {
        val language = localeTag.substringBefore('-').substringBefore('_')
        return if (language == "ru") dayMonth(date) else monthDay(date)
    }

    private fun shortDate(date: LocalDate): String = dayMonth(date)

    /**
     * Время для сброса квоты и короткой метки — всегда `HH:mm`, 24-часовое, как на вебе. В отличие
     * от `listStamp`/`messageStamp`, где часовой формат задаёт локаль, эти две строки исправлены
     * форматом: платформенный `SHORT` дал бы для `en` `10:40 AM`.
     */
    private fun LocalDateTime.hourMinute(): String = "${hour.pad2()}:${minute.pad2()}"

    private fun dayMonth(date: LocalDate): String =
        "${date.day.pad2()}.${date.month.number.pad2()}"

    private fun monthDay(date: LocalDate): String =
        "${date.month.number.pad2()}/${date.day.pad2()}"

    private fun Int.pad2(): String = toString().padStart(2, '0')

    /** Смещение в виде `GMT+3`, `GMT-5`, `GMT+5:30`, а для нуля — просто `GMT`. */
    private fun gmtOffset(offset: UtcOffset): String {
        val totalSeconds = offset.totalSeconds
        if (totalSeconds == 0) return "GMT"
        val sign = if (totalSeconds < 0) "-" else "+"
        val absolute = abs(totalSeconds)
        val hours = absolute / SECONDS_PER_HOUR
        val minutes = (absolute % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        return if (minutes == 0) "GMT$sign$hours"
        else "GMT$sign$hours:${minutes.pad2()}"
    }

    private companion object {
        const val SECONDS_PER_HOUR = 3600
        const val SECONDS_PER_MINUTE = 60
    }
}

/** [TimeFormat] из графа: провайдится один раз в корне приложения (на Android — в `MainActivity`). */
val LocalTimeFormat = staticCompositionLocalOf<TimeFormat> { error("TimeFormat не предоставлен") }
