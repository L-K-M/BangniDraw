package android.os

import java.lang.System

object SystemClock {
    /** Milliseconds on the clock touch timestamps use. */
    fun uptimeMillis(): Long = System.nanoTime() / 1_000_000L
}

/**
 * The shared code asks only whether a haptic or gesture introduced by some
 * API level exists. Everything it names has an iOS counterpart, so the level
 * reads as current.
 */
object Build {
    object VERSION {
        const val SDK_INT = 37
    }

    object VERSION_CODES {
        const val R = 30
    }
}
