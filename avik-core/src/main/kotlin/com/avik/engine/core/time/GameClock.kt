package com.avik.engine.core.time

import kotlin.math.ceil

data class StepBatch(
    val steps: Int,
    val fixedDelta: Float,
    val alpha: Float,
    val clampedDelta: Float
)

/**
 * Deterministic fixed-timestep accumulator with spiral-of-death guard.
 * Uses Double internally to reduce floating-point drift across long sessions.
 */
class GameClock(
    val fixedStepSeconds: Float = 1f / 60f,
    val maxFrameDeltaSeconds: Float = 0.05f,
    val maxStepsPerFrame: Int = 5
) {
    private val fixedStep: Double = fixedStepSeconds.toDouble()
    private val maxFrameDelta: Double = maxFrameDeltaSeconds.toDouble()
    private var accumulator: Double = 0.0

    var totalFixedSteps: Long = 0L
        private set

    val totalSimTimeSeconds: Double
        get() = totalFixedSteps.toDouble() * fixedStep

    val currentAlpha: Float
        get() = (accumulator / fixedStep).toFloat().coerceIn(0f, 1f)

    init {
        require(fixedStepSeconds.isFinite() && fixedStepSeconds > 0f) {
            "fixedStepSeconds must be finite and > 0, got $fixedStepSeconds"
        }
        require(maxFrameDeltaSeconds.isFinite() && maxFrameDeltaSeconds >= fixedStepSeconds) {
            "maxFrameDeltaSeconds must be >= fixedStepSeconds, got $maxFrameDeltaSeconds"
        }
        require(maxStepsPerFrame >= 1) {
            "maxStepsPerFrame must be >= 1, got $maxStepsPerFrame"
        }
    }

    fun advance(rawDeltaSeconds: Float, timeScale: Float = 1f): StepBatch {
        val safeRaw = if (rawDeltaSeconds.isFinite() && rawDeltaSeconds > 0f) {
            rawDeltaSeconds.toDouble()
        } else {
            0.0
        }
        val safeScale = if (timeScale.isFinite() && timeScale >= 0f) {
            timeScale.toDouble()
        } else {
            0.0
        }

        val clampedRaw = safeRaw.coerceAtMost(maxFrameDelta)
        accumulator += clampedRaw * safeScale

        val effectiveMaxSteps = if (safeScale > 1.0) {
            maxOf(maxStepsPerFrame, ceil((maxFrameDelta * safeScale) / fixedStep).toInt())
                .coerceAtMost(MAX_SCALED_STEPS)
        } else {
            maxStepsPerFrame
        }

        var steps = 0
        while (accumulator + EPSILON >= fixedStep && steps < effectiveMaxSteps) {
            accumulator = (accumulator - fixedStep).coerceAtLeast(0.0)
            steps++
        }

        // Drop excess backlog after hitting step cap to avoid spiral of death.
        if (steps == effectiveMaxSteps && accumulator + EPSILON >= fixedStep) {
            accumulator = 0.0
        }

        totalFixedSteps += steps
        return StepBatch(
            steps = steps,
            fixedDelta = fixedStepSeconds,
            alpha = currentAlpha,
            clampedDelta = clampedRaw.toFloat()
        )
    }

    fun resetAccumulator() {
        accumulator = 0.0
    }

    fun resetAll() {
        accumulator = 0.0
        totalFixedSteps = 0L
    }

    companion object {
        private const val EPSILON = 1e-9
        private const val MAX_SCALED_STEPS = 32
    }
}