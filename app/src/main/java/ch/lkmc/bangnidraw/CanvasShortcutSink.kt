package ch.lkmc.bangnidraw

import ch.lkmc.bangnidraw.engine.core.CanvasShortcut
import ch.lkmc.bangnidraw.engine.core.ShortcutContext

/** The canvas screen, as the platform's hardware-keyboard dispatcher sees it. */
internal interface CanvasShortcutSink {
    val shortcutContext: ShortcutContext

    fun onShortcut(shortcut: CanvasShortcut): Boolean
}
