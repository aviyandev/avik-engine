package com.avik.engine.audio

/**
 * Pure-JVM per-sound cooldown tracker, stale-command filter, and bounded drop-oldest SFX queue
 * used by [AndroidAudioEngine] so the game/UI thread never blocks or floods AudioFlinger.
 */
internal class SfxCooldownTracker(
    private val defaultCooldownNanos: Long = DEFAULT_COOLDOWN_NANOS
) {
    private val lastEnqueuedNanos = HashMap<String, Long>()

    fun shouldAllow(
        soundId: String,
        nowNanos: Long,
        minIntervalNanos: Long = defaultCooldownNanos
    ): Boolean {
        val prev = lastEnqueuedNanos[soundId]
        if (prev != null && (nowNanos - prev) < minIntervalNanos) {
            return false
        }
        lastEnqueuedNanos[soundId] = nowNanos
        return true
    }

    fun clear() {
        lastEnqueuedNanos.clear()
    }

    companion object {
        const val DEFAULT_COOLDOWN_NANOS = 45_000_000L
        const val DEFAULT_STALE_AGE_NANOS = 120_000_000L

        fun isStale(
            enqueuedAtNanos: Long,
            nowNanos: Long,
            maxAgeNanos: Long = DEFAULT_STALE_AGE_NANOS
        ): Boolean = (nowNanos - enqueuedAtNanos) > maxAgeNanos
    }
}

internal class BoundedSfxQueue<T>(val maxCapacity: Int = 24) {
    private val deque = ArrayDeque<T>(maxCapacity)

    val size: Int get() = deque.size

    /**
     * Enqueues [item], dropping the oldest entry if full. Returns true if an older item was dropped.
     */
    fun offerDropOldest(item: T): Boolean {
        var dropped = false
        if (deque.size >= maxCapacity) {
            deque.removeFirst()
            dropped = true
        }
        deque.addLast(item)
        return dropped
    }

    fun poll(): T? = if (deque.isEmpty()) null else deque.removeFirst()

    fun clear() {
        deque.clear()
    }
}
