package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.Foundation.NSByteCountFormatter
import platform.Foundation.NSByteCountFormatterCountStyleFile
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.create
import platform.Foundation.localTimeZone
import platform.Foundation.preferredLanguages
import platform.Foundation.timeZoneWithName
import kotlin.time.Instant

/**
 * iOS-реализация [PlatformFormatters] на `NSDateFormatter`/`NSByteCountFormatter`.
 *
 * Форматы дат, порядок дня и месяца и названия месяцев берёт ICU платформы по переданной локали;
 * размер файла — `NSByteCountFormatter` в системных единицах и с системным разделителем. Форматтер
 * собирается на вызов, поэтому смена локали видна сразу и не требует сброса кэша. `localeTag`
 * динамический: читает текущий язык процесса.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosPlatformFormatters @Inject constructor() : PlatformFormatters {

    override val localeTag: String
        get() = NSLocale.preferredLanguages.firstOrNull() as? String ?: "en"

    override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String {
        val formatter = formatter(localeTag, zoneId)
        formatter.timeStyle = NSDateFormatterShortStyle
        formatter.dateStyle = NSDateFormatterNoStyle
        return formatter.stringFromDate(moment.toNSDate())
    }

    override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String {
        val formatter = formatter(localeTag, zoneId)
        formatter.dateStyle = NSDateFormatterMediumStyle
        formatter.timeStyle = NSDateFormatterNoStyle
        return formatter.stringFromDate(moment.toNSDate())
    }

    override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String {
        val locale = NSLocale(localeIdentifier = localeTag)
        val formatter = formatter(localeTag, zoneId)
        formatter.setDateFormat(
            NSDateFormatter.dateFormatFromTemplate(
                "dMMM",
                options = 0uL,
                locale = locale,
            ),
        )
        return formatter.stringFromDate(moment.toNSDate())
    }

    override fun fileSize(bytes: Long): String =
        NSByteCountFormatter.stringFromByteCount(
            byteCount = bytes,
            countStyle = NSByteCountFormatterCountStyleFile,
        )

    private fun formatter(localeTag: String, zoneId: String): NSDateFormatter =
        NSDateFormatter().apply {
            locale = NSLocale(localeIdentifier = localeTag)
            timeZone = NSTimeZone.timeZoneWithName(zoneId) ?: NSTimeZone.localTimeZone
        }

    private fun Instant.toNSDate(): NSDate =
        NSDate.create(timeIntervalSince1970 = toEpochMilliseconds() / 1000.0)
}
