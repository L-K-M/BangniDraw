package ch.lkmc.bangnidraw

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import ch.lkmc.bangnidraw.engine.core.CanvasShortcut
import ch.lkmc.bangnidraw.engine.core.CanvasShortcuts
import ch.lkmc.bangnidraw.engine.core.KeyModifiers
import ch.lkmc.bangnidraw.engine.core.KeyPhase
import ch.lkmc.bangnidraw.engine.core.ShortcutContext
import ch.lkmc.bangnidraw.engine.core.ShortcutKey
import ch.lkmc.bangnidraw.engine.core.ThemeTone
import ch.lkmc.bangnidraw.ui.navigation.BangniNavHost
import ch.lkmc.bangnidraw.ui.theme.AppThemeViewModel
import ch.lkmc.bangnidraw.ui.theme.BangniTheme
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UIKit.UIKeyModifierAlternate
import platform.UIKit.UIKeyModifierCommand
import platform.UIKit.UIKeyModifierControl
import platform.UIKit.UIKeyModifierFlags
import platform.UIKit.UIKeyModifierShift
import platform.UIKit.UIKeyboardHIDUsageKeyboard0
import platform.UIKit.UIKeyboardHIDUsageKeyboardB
import platform.UIKit.UIKeyboardHIDUsageKeyboardC
import platform.UIKit.UIKeyboardHIDUsageKeyboardCloseBracket
import platform.UIKit.UIKeyboardHIDUsageKeyboardE
import platform.UIKit.UIKeyboardHIDUsageKeyboardG
import platform.UIKit.UIKeyboardHIDUsageKeyboardI
import platform.UIKit.UIKeyboardHIDUsageKeyboardL
import platform.UIKit.UIKeyboardHIDUsageKeyboardLeftAlt
import platform.UIKit.UIKeyboardHIDUsageKeyboardOpenBracket
import platform.UIKit.UIKeyboardHIDUsageKeyboardRightAlt
import platform.UIKit.UIKeyboardHIDUsageKeyboardS
import platform.UIKit.UIKeyboardHIDUsageKeyboardTab
import platform.UIKit.UIKeyboardHIDUsageKeyboardW
import platform.UIKit.UIKeyboardHIDUsageKeyboardY
import platform.UIKit.UIKeyboardHIDUsageKeyboardZ
import platform.UIKit.UIPress
import platform.UIKit.UIViewController

/**
 * `MainActivity`'s counterpart. The window's controller is Swift, because
 * Kotlin cannot override the category methods that hide the home indicator and
 * defer the screen edges; it hosts [viewController] and asks this for answers.
 */
class AppHost {
    /** The Compose UI. */
    val viewController: UIViewController

    /** The canvas is on screen: no bars, and strokes may start at the edges. */
    var isImmersive = false
        internal set(value) {
            if (field == value) return
            field = value
            onChromeChanged?.invoke()
        }

    /** Dark themes need a light status bar. */
    var isDark = false
        private set(value) {
            if (field == value) return
            field = value
            onChromeChanged?.invoke()
        }

    /** Set by the hosting controller; called when either answer changes. */
    var onChromeChanged: (() -> Unit)? = null

    internal var shortcutSink: CanvasShortcutSink? = null

    /**
     * No UIKit gesture feeds this one, which turns the edge swipe off: it
     * would leave the painting whenever a stroke starts at the left edge.
     */
    private val navigationEvents = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }

    init {
        viewController = ComposeUIViewController {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navigationEvents) {
                val themes = viewModel<AppThemeViewModel>(factory = IosAppGraph.viewModelFactory)
                val state by themes.uiState.collectAsStateWithLifecycle()
                val theme = state.appTheme ?: return@CompositionLocalProvider
                LaunchedEffect(theme.tone) { isDark = theme.tone == ThemeTone.DARK }
                BangniTheme(appTheme = theme) { BangniNavHost() }
            }
        }
        current = this
        keepSavingInBackground()
    }

    // ------------------------------------------------------------ keyboard

    /** Handles the shortcuts among [presses] and returns the rest. */
    fun pressesBegan(presses: Set<UIPress>): Set<UIPress> =
        presses.filterNotTo(mutableSetOf()) { dispatch(it, KeyPhase.DOWN) }

    /** Also for cancelled presses: a held eyedropper must still be released. */
    fun pressesEnded(presses: Set<UIPress>): Set<UIPress> =
        presses.filterNotTo(mutableSetOf()) { dispatch(it, KeyPhase.UP) }

    private fun dispatch(press: UIPress, phase: KeyPhase): Boolean {
        val sink = shortcutSink ?: return false
        val pressed = press.key ?: return false
        val key = shortcutKey(pressed.keyCode) ?: return false
        val flags = pressed.modifierFlags
        if (key != ShortcutKey.ALT && flags.has(UIKeyModifierAlternate)) return false

        val shortcut = CanvasShortcuts.resolve(key, phase, modifiers(flags)) ?: return false
        if (sink.shortcutContext == ShortcutContext.TEXT_INPUT && shortcut != CanvasShortcut.END_EYEDROPPER) {
            return false
        }
        return sink.onShortcut(shortcut)
    }

    /** Command is this platform's Ctrl; a Ctrl habit works too. */
    private fun modifiers(flags: UIKeyModifierFlags): KeyModifiers {
        val command = flags.has(UIKeyModifierCommand) || flags.has(UIKeyModifierControl)
        return when {
            command && flags.has(UIKeyModifierShift) -> KeyModifiers.CTRL_SHIFT
            command -> KeyModifiers.CTRL
            else -> KeyModifiers.NONE
        }
    }

    private fun UIKeyModifierFlags.has(flag: UIKeyModifierFlags) = this and flag != 0L

    private fun shortcutKey(code: Long): ShortcutKey? = when (code) {
        UIKeyboardHIDUsageKeyboardZ -> ShortcutKey.Z
        UIKeyboardHIDUsageKeyboardY -> ShortcutKey.Y
        UIKeyboardHIDUsageKeyboardOpenBracket -> ShortcutKey.LEFT_BRACKET
        UIKeyboardHIDUsageKeyboardCloseBracket -> ShortcutKey.RIGHT_BRACKET
        UIKeyboardHIDUsageKeyboardB -> ShortcutKey.B
        UIKeyboardHIDUsageKeyboardE -> ShortcutKey.E
        UIKeyboardHIDUsageKeyboardS -> ShortcutKey.S
        UIKeyboardHIDUsageKeyboardW -> ShortcutKey.W
        UIKeyboardHIDUsageKeyboardG -> ShortcutKey.G
        UIKeyboardHIDUsageKeyboardI -> ShortcutKey.I
        UIKeyboardHIDUsageKeyboard0 -> ShortcutKey.DIGIT_ZERO
        UIKeyboardHIDUsageKeyboardTab -> ShortcutKey.TAB
        UIKeyboardHIDUsageKeyboardL -> ShortcutKey.L
        UIKeyboardHIDUsageKeyboardC -> ShortcutKey.C
        UIKeyboardHIDUsageKeyboardLeftAlt, UIKeyboardHIDUsageKeyboardRightAlt -> ShortcutKey.ALT
        else -> null
    }

    // ---------------------------------------------------------- background

    /**
     * The leave checkpoint starts as the app goes to the background, where iOS
     * would freeze it within moments. This asks for the time to finish.
     */
    private fun keepSavingInBackground() {
        observeNotification(UIApplicationDidEnterBackgroundNotification) {
            val application = UIApplication.sharedApplication
            var task = UIBackgroundTaskInvalid
            fun finish() {
                if (task == UIBackgroundTaskInvalid) return
                application.endBackgroundTask(task)
                task = UIBackgroundTaskInvalid
            }
            task = application.beginBackgroundTaskWithName("checkpoint") { finish() }
            postToMain(CHECKPOINT_NANOS) { finish() }
        }
    }

    companion object {
        /** The app has one window, and its overlays are presented from here. */
        internal var current: AppHost? = null
            private set
        private const val CHECKPOINT_NANOS = 15_000_000_000L
    }
}
