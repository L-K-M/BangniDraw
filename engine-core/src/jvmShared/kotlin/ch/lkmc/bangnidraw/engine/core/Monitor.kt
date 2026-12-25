package ch.lkmc.bangnidraw.engine.core

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/**
 * The lock shared code guards its state with, instead of `Any()`.
 *
 * On the JVM every object is a monitor, so this class is empty and
 * [synchronized] is the language's own. Kotlin/Native has no object monitors:
 * the iOS build replaces this file with one that owns a recursive mutex
 * (`ios/src/iosMain/.../engine/core/Monitor.kt`). `@Synchronized` has no
 * native counterpart at all, so code the iOS app compiles takes a [Monitor]
 * explicitly.
 */
class Monitor

/** [block] with [lock] held. Reentrant on both platforms. */
@OptIn(ExperimentalContracts::class)
inline fun <R> synchronized(lock: Monitor, block: () -> R): R {
    contract { callsInPlace(block, InvocationKind.EXACTLY_ONCE) }
    return kotlin.synchronized(lock as Any, block)
}
