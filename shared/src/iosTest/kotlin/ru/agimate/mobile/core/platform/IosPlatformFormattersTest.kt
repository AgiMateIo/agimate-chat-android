package ru.agimate.mobile.core.platform

import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class IosPlatformFormattersTest {

    private val formatters = IosPlatformFormatters()
    private val moment = Instant.fromEpochSeconds(1_765_000_000)

    @Test
    fun `time and full date are non blank for english and russian`() {
        for (locale in listOf("en", "ru")) {
            assertTrue(formatters.timeOfDay(moment, "UTC", locale).isNotBlank())
            assertTrue(formatters.fullDate(moment, "UTC", locale).isNotBlank())
        }
    }

    @Test
    fun `day and month follows locale`() {
        val english = formatters.dayAndMonth(moment, "UTC", "en")
        val russian = formatters.dayAndMonth(moment, "UTC", "ru")
        assertTrue(english.isNotBlank())
        assertTrue(russian.isNotBlank())
        assertNotEquals(english, russian)
    }

    @Test
    fun `file size has digits and a unit and locale tag is non blank`() {
        val size = formatters.fileSize(1536L * 1024L)
        assertTrue(size.isNotBlank())
        assertTrue(size.any { it.isDigit() })
        assertTrue(size.any { it.isLetter() })
        assertTrue(formatters.localeTag.isNotBlank())
    }
}
