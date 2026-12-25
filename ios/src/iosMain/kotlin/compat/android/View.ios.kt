package android.view

import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType
import platform.UIKit.UISelectionFeedbackGenerator

object HapticFeedbackConstants {
    const val LONG_PRESS = 0
    const val VIRTUAL_KEY = 1
    const val CLOCK_TICK = 4
    const val CONTEXT_CLICK = 6
    const val CONFIRM = 16
    const val REJECT = 17
}

/** The screen, as far as the shared code knows it: something that can tick. */
class View internal constructor() {
    private val selection by lazy { UISelectionFeedbackGenerator() }
    private val notification by lazy { UINotificationFeedbackGenerator() }
    private val light by lazy {
        UIImpactFeedbackGenerator(UIImpactFeedbackStyle.UIImpactFeedbackStyleLight)
    }
    private val medium by lazy {
        UIImpactFeedbackGenerator(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium)
    }

    fun performHapticFeedback(constant: Int): Boolean {
        when (constant) {
            HapticFeedbackConstants.LONG_PRESS -> medium.impactOccurred()
            HapticFeedbackConstants.VIRTUAL_KEY,
            HapticFeedbackConstants.CONTEXT_CLICK,
            -> light.impactOccurred()
            HapticFeedbackConstants.CLOCK_TICK -> selection.selectionChanged()
            HapticFeedbackConstants.CONFIRM -> notification.notificationOccurred(
                UINotificationFeedbackType.UINotificationFeedbackTypeSuccess,
            )
            HapticFeedbackConstants.REJECT -> notification.notificationOccurred(
                UINotificationFeedbackType.UINotificationFeedbackTypeError,
            )
            else -> return false
        }
        return true
    }
}
