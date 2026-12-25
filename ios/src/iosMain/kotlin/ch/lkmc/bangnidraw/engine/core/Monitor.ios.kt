package ch.lkmc.bangnidraw.engine.core

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import platform.Foundation.NSRecursiveLock

/** Kotlin/Native objects are not monitors, so this one owns a recursive mutex. */
class Monitor {
    @PublishedApi
    internal val mutex = NSRecursiveLock()
}

/** [block] with [lock] held. Reentrant on both platforms. */
@OptIn(ExperimentalContracts::class)
inline fun <R> synchronized(lock: Monitor, block: () -> R): R {
    contract { callsInPlace(block, InvocationKind.EXACTLY_ONCE) }
    lock.mutex.lock()
    try {
        return block()
    } finally {
        lock.mutex.unlock()
    }
}
