package android.util

import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.synchronized
import platform.Foundation.NSLog

object Log {
    fun d(tag: String, message: String): Int = write("D", tag, message, null)
    fun i(tag: String, message: String): Int = write("I", tag, message, null)
    fun w(tag: String, message: String, error: Throwable? = null): Int = write("W", tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null): Int = write("E", tag, message, error)

    private fun write(level: String, tag: String, message: String, error: Throwable?): Int {
        val text = buildString {
            append(level).append('/').append(tag).append(": ").append(message)
            if (error != null) append('\n').append(error.stackTraceToString())
        }
        // NSLog's first argument is a format, and the text is not one.
        NSLog(text.replace("%", "%%"))
        return text.length
    }
}

/** Least recently used out first, bounded by [sizeOf]'s total. */
open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val lock = Monitor()
    private val entries = LinkedHashMap<K, V>()
    private var total = 0

    protected open fun sizeOf(key: K, value: V): Int = 1

    fun get(key: K): V? = synchronized(lock) {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        value
    }

    fun put(key: K, value: V): V? = synchronized(lock) {
        val previous = entries.remove(key)
        if (previous != null) total -= sizeOf(key, previous)
        entries[key] = value
        total += sizeOf(key, value)
        while (total > maxSize && entries.isNotEmpty()) {
            val (oldest, evicted) = entries.entries.first()
            entries.remove(oldest)
            total -= sizeOf(oldest, evicted)
        }
        previous
    }

    fun remove(key: K): V? = synchronized(lock) {
        val value = entries.remove(key) ?: return null
        total -= sizeOf(key, value)
        value
    }

    fun snapshot(): Map<K, V> = synchronized(lock) { LinkedHashMap(entries) }
}
