package com.maxrave.simpmusic.compat

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

// Fork: what Listen's own code used java.util.concurrent for, in a form every platform has.

/** A lock for short, non-suspending sections: `lock.hold { ... }`. */
class Lock : SynchronizedObject() {
    inline fun <T> hold(block: () -> T): T = synchronized(this, block)
}

/** A map several threads may read and write at once. Reads of [keys], [values] and [entries] are copies. */
class SyncMap<K, V> {
    private val lock = Lock()
    private val map = HashMap<K, V>()

    operator fun get(key: K): V? = lock.hold { map[key] }

    operator fun set(
        key: K,
        value: V,
    ) {
        lock.hold { map[key] = value }
    }

    fun put(
        key: K,
        value: V,
    ): V? = lock.hold { map.put(key, value) }

    fun putAll(from: Map<out K, V>) {
        lock.hold { map.putAll(from) }
    }

    fun remove(key: K): V? = lock.hold { map.remove(key) }

    fun containsKey(key: K): Boolean = lock.hold { map.containsKey(key) }

    /** The value for [key], made by [make] when there is none yet. [make] runs at most once per missing key. */
    fun getOrPut(
        key: K,
        make: () -> V,
    ): V = lock.hold { map.getOrPut(key, make) }

    /** Removes every entry [gone] says yes to. */
    fun removeIf(gone: (K, V) -> Boolean) {
        lock.hold { map.entries.removeAll { gone(it.key, it.value) } }
    }

    fun clear() {
        lock.hold { map.clear() }
    }

    val size: Int get() = lock.hold { map.size }

    fun isEmpty(): Boolean = size == 0

    val keys: Set<K> get() = lock.hold { map.keys.toSet() }

    val values: List<V> get() = lock.hold { map.values.toList() }

    val entries: Map<K, V> get() = lock.hold { map.toMap() }
}
