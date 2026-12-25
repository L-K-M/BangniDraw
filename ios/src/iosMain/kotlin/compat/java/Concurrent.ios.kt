package java.util.concurrent

import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.synchronized

/** A map under one lock: the shared code needs its atomicity, not its striping. */
class ConcurrentHashMap<K, V> : AbstractMutableMap<K, V>() {
    private val lock = Monitor()
    private val map = HashMap<K, V>()

    override val size: Int get() = synchronized(lock) { map.size }

    /** A snapshot, so iteration never races a writer; it does not write through. */
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
        get() = synchronized(lock) { HashMap(map).entries }

    override val keys: MutableSet<K> get() = synchronized(lock) { HashMap(map).keys }

    override fun put(key: K, value: V): V? = synchronized(lock) { map.put(key, value) }
    override fun get(key: K): V? = synchronized(lock) { map[key] }
    override fun containsKey(key: K): Boolean = synchronized(lock) { map.containsKey(key) }
    override fun remove(key: K): V? = synchronized(lock) { map.remove(key) }
    override fun clear() = synchronized(lock) { map.clear() }

    fun remove(key: K, value: V): Boolean = synchronized(lock) {
        val matches = map.containsKey(key) && map[key] == value
        if (matches) map.remove(key)
        matches
    }

    fun computeIfAbsent(key: K, create: (K) -> V): V = synchronized(lock) {
        map.getOrPut(key) { create(key) }
    }

    companion object {
        fun <T> newKeySet(): MutableSet<T> = ConcurrentSet()
    }
}

private class ConcurrentSet<T> : AbstractMutableSet<T>() {
    private val lock = Monitor()
    private val set = HashSet<T>()

    override val size: Int get() = synchronized(lock) { set.size }
    override fun add(element: T): Boolean = synchronized(lock) { set.add(element) }
    override fun remove(element: T): Boolean = synchronized(lock) { set.remove(element) }
    override fun contains(element: T): Boolean = synchronized(lock) { set.contains(element) }
    override fun clear() = synchronized(lock) { set.clear() }
    override fun iterator(): MutableIterator<T> = synchronized(lock) { HashSet(set).iterator() }
}

class ConcurrentLinkedQueue<T : Any> {
    private val lock = Monitor()
    private val queue = ArrayDeque<T>()

    val size: Int get() = synchronized(lock) { queue.size }

    fun add(element: T): Boolean = synchronized(lock) { queue.add(element) }
    fun poll(): T? = synchronized(lock) { queue.removeFirstOrNull() }
}
