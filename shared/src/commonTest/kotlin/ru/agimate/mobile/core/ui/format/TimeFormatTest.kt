package ru.agimate.mobile.core.ui.format

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ru.agimate.mobile.core.platform.PlatformFormatters
import ru.agimate.mobile.testing.FakePlatformFormatters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class TimeFormatTest {

    private val moscow = TimeZone.of("Europe/Moscow")
    private val today = LocalDate(2026, 12, 16)
    private val timeFormat = TimeFormat(FakePlatformFormatters())

    @Test
    fun `reset moment today shows only time and offset`() {
        assertEquals(
            "13:40 GMT+3",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `reset moment on another day uses comma and ru day-month`() {
        assertEquals(
            "10.12, 13:40 GMT+3",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `reset moment with regional ru tag uses ru day-month`() {
        assertEquals(
            "10.12, 13:40 GMT+3",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru-RU",
            ),
        )
    }

    @Test
    fun `reset moment on another day uses en month-day`() {
        assertEquals(
            "12/10, 13:40 GMT+3",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment in UTC has bare GMT suffix`() {
        assertEquals(
            "10:40 GMT",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = TimeZone.of("UTC"),
                today = today,
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment in Kolkata has half-hour offset`() {
        assertEquals(
            "16:10 GMT+5:30",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = TimeZone.of("Asia/Kolkata"),
                today = today,
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment in Kathmandu has quarter-hour offset`() {
        assertEquals(
            "16:25 GMT+5:45",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = TimeZone.of("Asia/Kathmandu"),
                today = today,
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment in Berlin summer has DST offset`() {
        assertEquals(
            "12:40 GMT+2",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-07-15T10:40:00Z"),
                zone = TimeZone.of("Europe/Berlin"),
                today = LocalDate(2026, 7, 15),
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment with negative offset uses minus sign`() {
        assertEquals(
            "10:40 GMT-5",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-01-15T15:40:00Z"),
                zone = TimeZone.of("America/New_York"),
                today = LocalDate(2026, 1, 15),
                localeTag = "en",
            ),
        )
    }

    @Test
    fun `reset moment compares today in the given zone`() {
        assertEquals(
            "17.12, 01:40 GMT+3",
            timeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T22:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `reset and short date-time keep 24-hour clock regardless of platform time format`() {
        val twelveHour = object : PlatformFormatters {
            override val localeTag: String = "en"
            override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String = "10:40 AM"
            override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String = "Dec 10, 2026"
            override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String = "Dec 10"
            override fun fileSize(bytes: Long): String = "$bytes B"
        }
        val format = TimeFormat(twelveHour)

        assertEquals(
            "10.12, 13:40 GMT+3",
            format.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
        assertEquals(
            "10.12 13:40",
            format.shortDateTime(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
        assertEquals(
            "13:40",
            format.shortDateTime(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `short date-time of null is empty`() {
        assertEquals(
            "",
            timeFormat.shortDateTime(
                moment = null,
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `short date-time today shows only time`() {
        assertEquals(
            "13:40",
            timeFormat.shortDateTime(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `short date-time on another day uses ru day-month`() {
        assertEquals(
            "10.12 13:40",
            timeFormat.shortDateTime(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "ru",
            ),
        )
    }

    @Test
    fun `short date-time on another day keeps day-month for en`() {
        assertEquals(
            "10.12 13:40",
            timeFormat.shortDateTime(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                localeTag = "en",
            ),
        )
    }
}
