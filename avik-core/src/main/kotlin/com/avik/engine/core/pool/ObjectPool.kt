package com.avik.engine.core.pool

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Reusable object pool to reduce allocations and GC pauses on hot paths
 * (bullets, particles, floating text). Prevents accidental double-release.
 */
class ObjectPool<T : Any>(
    private val factory: () -> T,
    private val reset: (T) -> Unit = {},
    initialCapacity: Int = 0,
    val maxCapacity: Int = 512
) {
    private val available = ArrayDeque<T>()
    private val inPool: MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

    val availableCount: Int get() = available.size

    var totalCreated: Int = 0
        private set

    init {
        require(initialCapacity >= 0) { "initialCapacity must be >= 0, got $initialCapacity" }
        require(maxCapacity >= 1) { "maxCapacity must be >= 1, got $maxCapacity" }
        prewarm(initialCapacity.coerceAtMost(maxCapacity))
    }

    fun prewarm(count: Int) {
        require(count >= 0) { "prewarm count must be >= 0, got $count" }
        while (available.size < maxCapacity && available.size < count) {
            val item = factory()
            totalCreated++
            available.addLast(item)
            inPool.add(item)
        }
    }

    fun acquire(): T {
        if (available.isNotEmpty()) {
            val item = available.removeLast()
            inPool.remove(item)
            return item
        }
        totalCreated++
        return factory()
    }

    /**
     * Returns true if the item was accepted back into the pool.
     * Returns false if it is already pooled or the pool is at maxCapacity.
     */
    fun release(item: T): Boolean {
        if (item in inPool) return false
        if (available.size >= maxCapacity) return false
        reset(item)
        available.addLast(item)
        inPool.add(item)
        return true
    }

    fun clear() {
        available.clear()
        inPool.clear()
    }
}