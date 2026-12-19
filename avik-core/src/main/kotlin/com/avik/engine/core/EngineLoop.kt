package com.avik.engine.core

import com.avik.engine.core.time.GameClock
import com.avik.engine.core.time.StepBatch

/**
 * Host-agnostic frame driver wrapping GameClock, pause/resume, and time scaling.
 */
class EngineLoop(
    val clock: GameClock = GameClock(),
    private val onFixedUpdate: (fixedDelta: Float) -> Unit,
    private val onRender: (alpha: Float) -> Unit = {}
) {
    var isPaused: Boolean = false
        private set

    var timeScale: Float = 1f
        set(value) {
            require(value.isFinite() && value >= 0f) {
                "timeScale must be finite and >= 0, got $value"
            }
            field = value
        }

    var frameCount: Long = 0L
        private set

    val totalTicks: Long get() = clock.totalFixedSteps
    val simTimeSeconds: Double get() = clock.totalSimTimeSeconds

    fun pause() {
        isPaused = true
    }

    fun resume() {
        if (isPaused) {
            isPaused = false
            // Drop any fractional backlog accumulated before the pause.
            clock.resetAccumulator()
        }
    }

    fun reset() {
        isPaused = false
        timeScale = 1f
        frameCount = 0L
        clock.resetAll()
    }

    fun stepFrame(rawDeltaSeconds: Float): StepBatch {
        frameCount++
        val batch = if (isPaused) {
            StepBatch(
                steps = 0,
                fixedDelta = clock.fixedStepSeconds,
                alpha = clock.currentAlpha,
                clampedDelta = 0f
            )
        } else {
            clock.advance(rawDeltaSeconds, timeScale)
        }

        repeat(batch.steps) {
            onFixedUpdate(batch.fixedDelta)
        }
        onRender(batch.alpha)
        return batch
    }
}