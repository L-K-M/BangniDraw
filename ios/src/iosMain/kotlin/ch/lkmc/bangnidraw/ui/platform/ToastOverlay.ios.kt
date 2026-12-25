package ch.lkmc.bangnidraw.ui.platform

import ch.lkmc.bangnidraw.AppHost
import ch.lkmc.bangnidraw.postToMain
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGRectZero
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIAccessibilityAnnouncementNotification
import platform.UIKit.UIAccessibilityPostNotification
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIFontTextStyleSubheadline
import platform.UIKit.UILabel
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.UIKit.setIsAccessibilityElement

/** A short message near the bottom of the screen that never takes a touch. */
internal object ToastOverlay {
    private var showing: UIView? = null

    fun show(text: String, seconds: Double) {
        val window = AppHost.current?.viewController?.view?.window ?: return
        showing?.removeFromSuperview()
        val bubble = bubble(text, window)
        showing = bubble
        window.addSubview(bubble)
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, text)

        bubble.alpha = 0.0
        UIView.animateWithDuration(FADE_SECONDS) { bubble.alpha = 1.0 }
        postToMain((seconds * NANOS_PER_SECOND).toLong()) {
            UIView.animateWithDuration(
                duration = FADE_SECONDS,
                animations = { bubble.alpha = 0.0 },
                completion = {
                    bubble.removeFromSuperview()
                    if (showing === bubble) showing = null
                },
            )
        }
    }

    private fun bubble(text: String, window: UIWindow): UIView {
        val label = UILabel(CGRectZero.readValue()).apply {
            this.text = text
            font = UIFont.preferredFontForTextStyle(UIFontTextStyleSubheadline)
            textColor = UIColor.whiteColor
            textAlignment = NSTextAlignmentCenter
            numberOfLines = 0
            setIsAccessibilityElement(false)
        }
        val (windowWidth, windowHeight) = window.bounds.useContents { size.width to size.height }
        val bottomInset = window.safeAreaInsets.useContents { bottom }
        val widest = minOf(windowWidth - 2 * (MARGIN + PADDING_X), MAX_TEXT_WIDTH)
        val (textWidth, textHeight) = label.sizeThatFits(CGSizeMake(widest, windowHeight))
            .useContents { minOf(width, widest) to height }
        val width = textWidth + 2 * PADDING_X
        val height = textHeight + 2 * PADDING_Y
        label.setFrame(CGRectMake(PADDING_X, PADDING_Y, textWidth, textHeight))

        return UIView(
            CGRectMake((windowWidth - width) / 2, windowHeight - bottomInset - RISE - height, width, height),
        ).apply {
            backgroundColor = UIColor(white = 0.13, alpha = 0.95)
            layer.cornerRadius = minOf(height / 2, MAX_CORNER)
            userInteractionEnabled = false
            addSubview(label)
        }
    }

    private const val FADE_SECONDS = 0.2
    private const val NANOS_PER_SECOND = 1e9
    private const val MARGIN = 24.0
    private const val PADDING_X = 20.0
    private const val PADDING_Y = 12.0
    private const val MAX_TEXT_WIDTH = 480.0
    private const val MAX_CORNER = 22.0

    /** Above the home indicator and the canvas's bottom controls, as on Android. */
    private const val RISE = 64.0
}
