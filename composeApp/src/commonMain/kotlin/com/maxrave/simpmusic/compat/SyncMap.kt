/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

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

/** A set several threads may read and write at once. */
class SyncSet<T> {
    private val lock = Lock()
    private val set = HashSet<T>()

    operator fun contains(item: T): Boolean = lock.hold { item in set }

    fun add(item: T): Boolean = lock.hold { set.add(item) }

    operator fun plusAssign(item: T) {
        add(item)
    }

    fun remove(item: T): Boolean = lock.hold { set.remove(item) }

    operator fun minusAssign(item: T) {
        remove(item)
    }

    fun clear() {
        lock.hold { set.clear() }
    }

    val size: Int get() = lock.hold { set.size }

    /** A copy of what is in it now. */
    fun toSet(): Set<T> = lock.hold { set.toSet() }
}

/** Puts [value] under [key] unless something is there already. */
fun <K, V> MutableMap<K, V>.putIfMissing(
    key: K,
    value: V,
) {
    if (!containsKey(key)) put(key, value)
}
