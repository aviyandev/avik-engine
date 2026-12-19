package com.avik.engine.fx

/**
 * Brief freeze-frame timer for juicy impacts (hits, explosions, boss phases).
 * Call update(dt) before World.step(dt); skip simulation update while it returns true.
 */
class HitStop {
    var remainingSeconds: Float = 0f
        private set

    val isActive: Boolean get() = remainingSeconds > 0f

    fun trigger(durationSeconds: Float) {
        if (!durationSeconds.isFinite() || durationSeconds <= 0f) return
        if (durationSeconds > remainingSeconds) {
            remainingSeconds = durationSeconds
        }
    }

    fun update(rawDeltaSeconds: Float): Boolean {
        if (remainingSeconds <= 0f) return false
        if (!rawDeltaSeconds.isFinite() || rawDeltaSeconds <= 0f) return true
        remainingSeconds = (remainingSeconds - rawDeltaSeconds).coerceAtLeast(0f)
        return remainingSeconds > 0f
    }

    fun reset() {
        remainingSeconds = 0f
    }
}