package android.animation

import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

object ValueAnimator {
    /** Android's "remove animations" is iOS's Reduce Motion. */
    fun areAnimatorsEnabled(): Boolean = !UIAccessibilityIsReduceMotionEnabled()
}
