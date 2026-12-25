package ch.lkmc.bangnidraw

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNotificationName
import platform.Foundation.NSOperationQueue

/** Runs [action] on Main for every [name]; pass the result to `removeObserver` to stop. */
internal fun observeNotification(name: NSNotificationName, action: () -> Unit): Any =
    NSNotificationCenter.defaultCenter.addObserverForName(
        name = name,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
    ) { action() }
