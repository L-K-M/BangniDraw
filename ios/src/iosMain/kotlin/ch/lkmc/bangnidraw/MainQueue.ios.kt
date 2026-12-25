package ch.lkmc.bangnidraw

import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/** Runs [block] on the main thread, after everything already queued there. */
internal fun postToMain(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

internal fun postToMain(delayNanos: Long, block: () -> Unit) = dispatch_after(
    dispatch_time(DISPATCH_TIME_NOW, delayNanos.coerceAtLeast(0)),
    dispatch_get_main_queue(),
    block,
)
