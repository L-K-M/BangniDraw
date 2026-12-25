package java.util.concurrent.atomic

import kotlin.concurrent.atomics.AtomicBoolean as NativeBoolean
import kotlin.concurrent.atomics.AtomicInt as NativeInt
import kotlin.concurrent.atomics.AtomicLong as NativeLong
import kotlin.concurrent.atomics.AtomicReference as NativeReference
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.incrementAndFetch

class AtomicBoolean(initial: Boolean = false) {
    private val value = NativeBoolean(initial)

    fun get(): Boolean = value.load()
    fun set(next: Boolean) = value.store(next)
    fun getAndSet(next: Boolean): Boolean = value.exchange(next)
    fun compareAndSet(expected: Boolean, next: Boolean): Boolean = value.compareAndSet(expected, next)
}

class AtomicInteger(initial: Int = 0) {
    private val value = NativeInt(initial)

    fun get(): Int = value.load()
    fun set(next: Int) = value.store(next)
    fun incrementAndGet(): Int = value.incrementAndFetch()
    fun getAndIncrement(): Int = value.fetchAndIncrement()
    fun compareAndSet(expected: Int, next: Int): Boolean = value.compareAndSet(expected, next)
}

class AtomicLong(initial: Long = 0L) {
    private val value = NativeLong(initial)

    fun get(): Long = value.load()
    fun set(next: Long) = value.store(next)
    fun incrementAndGet(): Long = value.incrementAndFetch()
    fun getAndIncrement(): Long = value.fetchAndIncrement()
    fun compareAndSet(expected: Long, next: Long): Boolean = value.compareAndSet(expected, next)
}

class AtomicReference<T>(initial: T) {
    private val value = NativeReference(initial)

    fun get(): T = value.load()
    fun set(next: T) = value.store(next)
    fun getAndSet(next: T): T = value.exchange(next)
    fun compareAndSet(expected: T, next: T): Boolean = value.compareAndSet(expected, next)
}
