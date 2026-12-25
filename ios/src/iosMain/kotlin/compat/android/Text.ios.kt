package android.text.format

import android.content.Context
import ch.lkmc.bangnidraw.appLocale
import java.lang.System
import kotlin.math.pow
import kotlin.math.roundToLong
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSRelativeDateTimeFormatter
import platform.Foundation.NSRelativeDateTimeFormatterStyleNamed
import platform.Foundation.dateWithTimeIntervalSince1970

/** Android's short sizes, rounded the way `Formatter.formatShortFileSize` rounds. */
object Formatter {
    private val UNITS = listOf("B", "kB", "MB", "GB", "TB", "PB")
    private const val UNIT = 1000.0
    private const val NEXT_UNIT_ABOVE = 900.0

    fun formatShortFileSize(@Suppress("UNUSED_PARAMETER") context: Context, bytes: Long): String {
        var value = bytes.coerceAtLeast(0).toDouble()
        var unit = 0
        while (value > NEXT_UNIT_ABOVE && unit < UNITS.lastIndex) {
            value /= UNIT
            unit++
        }
        val decimals = when {
            unit == 0 || value >= 10 -> 0
            value < 1 -> 2
            else -> 1
        }
        return "${fixed(value, decimals)} ${UNITS[unit]}"
    }

    /** [value] with exactly [decimals] places, half away from zero, never in exponent form. */
    internal fun fixed(value: Double, decimals: Int): String {
        if (!value.isFinite()) return value.toString()
        val scale = 10.0.pow(decimals)
        val scaled = (kotlin.math.abs(value) * scale).roundToLong()
        val sign = if (value < 0 && scaled != 0L) "-" else ""
        val whole = scaled / scale.toLong()
        if (decimals == 0) return "$sign$whole"
        return "$sign$whole." + (scaled % scale.toLong()).toString().padStart(decimals, '0')
    }
}

object DateUtils {
    private const val MINUTE_MILLIS = 60_000L
    private const val WEEK_MILLIS = 7 * 24 * 60 * MINUTE_MILLIS
    private const val MILLIS_PER_SECOND = 1_000.0

    /** "5 minutes ago" within a week, a date before that. */
    fun getRelativeTimeSpanString(startMillis: Long): CharSequence {
        val now = System.currentTimeMillis()
        val then = NSDate.dateWithTimeIntervalSince1970(startMillis / MILLIS_PER_SECOND)
        if (now - startMillis >= WEEK_MILLIS) {
            return NSDateFormatter().run {
                locale = appLocale
                dateStyle = NSDateFormatterMediumStyle
                timeStyle = NSDateFormatterNoStyle
                stringFromDate(then)
            }
        }
        // Whole minutes, as on Android: a shelf that counts seconds is noise.
        val elapsedMinutes = ((now - startMillis) / MINUTE_MILLIS).coerceAtLeast(0)
        return NSRelativeDateTimeFormatter().run {
            locale = appLocale
            if (elapsedMinutes == 0L) dateTimeStyle = NSRelativeDateTimeFormatterStyleNamed
            localizedStringFromTimeInterval(-(elapsedMinutes * MINUTE_MILLIS / MILLIS_PER_SECOND))
        }
    }
}
