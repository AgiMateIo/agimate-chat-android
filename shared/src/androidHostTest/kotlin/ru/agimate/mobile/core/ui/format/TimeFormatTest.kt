package ru.agimate.mobile.core.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class TimeFormatTest {

    private val moscow = ZoneId.of("Europe/Moscow")
    private val today = LocalDate.of(2026, 12, 16)
    private val ru = Locale.forLanguageTag("ru")
    private val en = Locale.forLanguageTag("en")

    @Test
    fun `reset moment today shows only time and offset`() {
        assertEquals(
            "13:40 GMT+3",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `reset moment on another day uses comma and ru day-month`() {
        assertEquals(
            "10.12, 13:40 GMT+3",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `reset moment on another day uses en month-day`() {
        assertEquals(
            "12/10, 13:40 GMT+3",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment in UTC has bare GMT suffix`() {
        assertEquals(
            "10:40 GMT",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = ZoneId.of("UTC"),
                today = today,
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment in Kolkata has half-hour offset`() {
        assertEquals(
            "16:10 GMT+5:30",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = ZoneId.of("Asia/Kolkata"),
                today = today,
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment in Kathmandu has quarter-hour offset`() {
        assertEquals(
            "16:25 GMT+5:45",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = ZoneId.of("Asia/Kathmandu"),
                today = today,
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment in Berlin summer has DST offset`() {
        assertEquals(
            "12:40 GMT+2",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-07-15T10:40:00Z"),
                zone = ZoneId.of("Europe/Berlin"),
                today = LocalDate.of(2026, 7, 15),
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment with negative offset uses minus sign`() {
        assertEquals(
            "10:40 GMT-5",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-01-15T15:40:00Z"),
                zone = ZoneId.of("America/New_York"),
                today = LocalDate.of(2026, 1, 15),
                locale = en,
            ),
        )
    }

    @Test
    fun `reset moment compares today in the given zone`() {
        assertEquals(
            "17.12, 01:40 GMT+3",
            TimeFormat.resetMoment(
                moment = Instant.parse("2026-12-16T22:40:00Z"),
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `short date-time of null is empty`() {
        assertEquals(
            "",
            TimeFormat.shortDateTime(
                moment = null,
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `short date-time today shows only time`() {
        assertEquals(
            "13:40",
            TimeFormat.shortDateTime(
                moment = Instant.parse("2026-12-16T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `short date-time on another day uses ru day-month`() {
        assertEquals(
            "10.12 13:40",
            TimeFormat.shortDateTime(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = ru,
            ),
        )
    }

    @Test
    fun `short date-time on another day keeps day-month for en`() {
        assertEquals(
            "10.12 13:40",
            TimeFormat.shortDateTime(
                moment = Instant.parse("2026-12-10T10:40:00Z"),
                zone = moscow,
                today = today,
                locale = en,
            ),
        )
    }
}
