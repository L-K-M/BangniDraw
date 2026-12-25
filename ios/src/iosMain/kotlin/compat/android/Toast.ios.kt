package android.widget

import android.content.Context
import ch.lkmc.bangnidraw.ui.platform.ToastOverlay

/** Android's transient message, drawn by [ToastOverlay]. */
class Toast private constructor(private val text: String, private val seconds: Double) {
    fun show() = ToastOverlay.show(text, seconds)

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        private const val SHORT_SECONDS = 2.0
        private const val LONG_SECONDS = 3.5

        fun makeText(context: Context, resId: Int, duration: Int): Toast =
            Toast(context.getString(resId), if (duration == LENGTH_LONG) LONG_SECONDS else SHORT_SECONDS)
    }
}
