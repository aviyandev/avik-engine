package com.avik.engine.core.time

typealias Easing = (Float) -> Float

object Easings {
    val Linear: Easing = { t -> t }
    val EaseInQuad: Easing = { t -> t * t }
    val EaseOutQuad: Easing = { t -> 1f - (1f - t) * (1f - t) }
    val EaseInOutQuad: Easing = { t ->
        if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f) * (-2f * t + 2f) * 0.5f
    }
    val EaseOutCubic: Easing = { t ->
        val u = 1f - t
        1f - u * u * u
    }
    val EaseOutBack: Easing = { t ->
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val u = t - 1f
        1f + c3 * u * u * u + c1 * u * u
    }
}

class TweenHandle internal constructor(private val task: TweenTask) {
    val isDone: Boolean get() = task.cancelled || task.completed

    fun cancel() {
        task.cancelled = true
    }
}

internal class TweenTask(
    val from: Float,
    val to: Float,
    val duration: Double,
    val easing: Easing,
    val onUpdate: (Float) -> Unit,
    val onComplete: (() -> Unit)?,
    var elapsed: Double = 0.0,
    var cancelled: Boolean = false,
    var completed: Boolean = false
)

/**
 * Lightweight numeric tween runner driven by EngineLoop / World fixed delta.
 * Zero-duration tweens resolve cleanly on the next update() call.
 */
class TweenRunner {
    private val tasks = mutableListOf<TweenTask>()

    val activeCount: Int get() = tasks.count { !it.cancelled && !it.completed }

    fun to(
        from: Float,
        to: Float,
        durationSeconds: Float,
        easing: Easing = Easings.Linear,
        onUpdate: (Float) -> Unit,
        onComplete: (() -> Unit)? = null
    ): TweenHandle {
        require(durationSeconds.isFinite() && durationSeconds >= 0f) {
            "durationSeconds must be finite and >= 0, got $durationSeconds"
        }
        val task = TweenTask(
            from = from,
            to = to,
            duration = durationSeconds.toDouble(),
            easing = easing,
            onUpdate = onUpdate,
            onComplete = onComplete
        )
        tasks.add(task)
        return TweenHandle(task)
    }

    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds < 0f || tasks.isEmpty()) return
        val dt = deltaSeconds.toDouble()
        val snapshot = tasks.toList()

        for (task in snapshot) {
            if (task.cancelled || task.completed) continue
            task.elapsed += dt

            val rawT = if (task.duration <= 0.0) {
                1f
            } else {
                (task.elapsed / task.duration).toFloat().coerceIn(0f, 1f)
            }
            val easedT = task.easing(rawT)
            val value = task.from + (task.to - task.from) * easedT
            task.onUpdate(value)

            if (rawT >= 1f) {
                task.completed = true
                if (!task.cancelled) {
                    task.onComplete?.invoke()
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
}