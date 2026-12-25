package java.lang

import kotlin.math.PI as KOTLIN_PI
import kotlin.math.floor
import kotlin.math.pow as kotlinPow
import platform.Foundation.NSDate
import platform.Foundation.NSProcessInfo
import platform.Foundation.timeIntervalSince1970
import platform.posix.CLOCK_UPTIME_RAW
import platform.posix.clock_gettime_nsec_np

object System {
    /**
     * Nanoseconds on `mach_absolute_time`'s clock, the one `UITouch.timestamp`
     * counts in: input timestamps and engine clocks must share a zero.
     */
    fun nanoTime(): Long = clock_gettime_nsec_np(CLOCK_UPTIME_RAW.toUInt()).toLong()

    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * MILLIS_PER_SECOND).toLong()

    private const val MILLIS_PER_SECOND = 1_000.0
}

object Math {
    const val PI: Double = KOTLIN_PI

    fun pow(base: Double, exponent: Double): Double = base.kotlinPow(exponent)

    /** Ties go up, as on the JVM; NaN is 0. */
    fun round(value: Float): Int = when {
        value.isNaN() -> 0
        else -> floor(value.toDouble() + 0.5).toInt()
    }

    fun toDegrees(radians: Double): Double = radians * DEGREES_PER_RADIAN

    fun toRadians(degrees: Double): Double = degrees * RADIANS_PER_DEGREE

    fun floorDiv(dividend: Long, divisor: Long): Long = dividend.floorDiv(divisor)

    fun floorMod(dividend: Long, divisor: Long): Long = dividend.mod(divisor)

    private const val DEGREES_PER_RADIAN = 57.29577951308232
    private const val RADIANS_PER_DEGREE = 0.017453292519943295
}

/** Only the question the `.bangni` reader asks: how much may this process hold? */
class Runtime private constructor() {

    /**
     * Half the device's memory. iOS ends a foreground app near that mark
     * (without the increased-memory entitlement), so it plays the part the
     * JVM's heap ceiling plays on Android.
     */
    fun maxMemory(): Long = (NSProcessInfo.processInfo.physicalMemory / 2u).toLong()

    companion object {
        private val current = Runtime()

        fun getRuntime(): Runtime = current
    }
}

class SecurityException(message: String? = null) : RuntimeException(message)
