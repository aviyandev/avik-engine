package com.avik.engine.core.time

/**
 * Handle returned when scheduling a timer. Call cancel() to stop future invocations.
 */
class TimerHandle internal constructor(private val task: TimerTask) {
    val isActive: Boolean get() = !task.cancelled && !task.completed

    fun cancel() {
        task.cancelled = true
    }
}

internal class TimerTask(
    var remaining: Double,
    val interval: Double?,
    val action: () -> Unit,
    var cancelled: Boolean = false,
    var completed: Boolean = false
)

/**
 * Pure Kotlin deterministic timer scheduler.
 * Newly scheduled timers inside a callback begin ticking on the next update().
 */
class TimerScheduler {
    private val tasks = mutableListOf<TimerTask>()

    val activeCount: Int get() = tasks.count { !it.cancelled && !it.completed }

    fun after(delaySeconds: Float, action: () -> Unit): TimerHandle {
        require(delaySeconds.isFinite() && delaySeconds >= 0f) {
            "delaySeconds must be finite and >= 0, got $delaySeconds"
        }
        val task = TimerTask(remaining = delaySeconds.toDouble(), interval = null, action = action)
        tasks.add(task)
        return TimerHandle(task)
    }

    fun every(
        intervalSeconds: Float,
        initialDelaySeconds: Float = intervalSeconds,
        action: () -> Unit
    ): TimerHandle {
        require(intervalSeconds.isFinite() && intervalSeconds > 0f) {
            "intervalSeconds must be finite and > 0, got $intervalSeconds"
        }
        require(initialDelaySeconds.isFinite() && initialDelaySeconds >= 0f) {
            "initialDelaySeconds must be finite and >= 0, got $initialDelaySeconds"
        }
        val task = TimerTask(
            remaining = initialDelaySeconds.toDouble(),
            interval = intervalSeconds.toDouble(),
            action = action
        )
        tasks.add(task)
        return TimerHandle(task)
    }

    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds < 0f || tasks.isEmpty()) return
        val dt = deltaSeconds.toDouble()
        val snapshot = tasks.toList()

        for (task in snapshot) {
            if (task.cancelled || task.completed) continue
            task.remaining -= dt

            if (task.interval == null) {
                if (task.remaining <= EPSILON) {
                    task.completed = true
                    task.action()
                }
            } else {
                var safety = 0
                while (task.remaining <= EPSILON && !task.cancelled && safety < MAX_CATCHUP_TICKS) {
                    task.remaining += task.interval
                    task.action()
                    safety++
                }
                if (safety == MAX_CATCHUP_TICKS && task.remaining <= EPSILON) {
                    task.remaining = task.interval
                }
            }
        }

        tasks.removeAll { it.cancelled || it.completed }
    }

    fun clear() {
        for (task in tasks) {
            task.cancelled = true
        }
        tasks.clear()
    }

companion object {
        // 1 microsecond tolerance absorbs Float->Double rounding (~1e-8) without firing early.
        private const val EPSILON = 1e-6
        private const val MAX_CATCHUP_TICKS = 16
    }
}