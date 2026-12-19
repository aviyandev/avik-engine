package com.avik.engine.core.time

import com.avik.engine.core.EngineLoop
import org.junit.Assert.assertEquals
import org.junit.Test

class GameClockAndLoopTest {
    private val tol = 1e-4f

    @Test
    fun accumulatesPartialFramesAndInterpolatesAlpha() {
        val clock = GameClock(fixedStepSeconds = 0.01f, maxFrameDeltaSeconds = 0.05f, maxStepsPerFrame = 5)

        val first = clock.advance(0.025f)
        assertEquals(2, first.steps)
        assertEquals(0.5f, first.alpha, tol)

        val second = clock.advance(0.005f)
        assertEquals(1, second.steps)
        assertEquals(0f, second.alpha, tol)
        assertEquals(3L, clock.totalFixedSteps)
    }

    @Test
    fun clampsLargeSpikesAndDropsBacklog() {
        val clock = GameClock(fixedStepSeconds = 0.01f, maxFrameDeltaSeconds = 0.05f, maxStepsPerFrame = 3)

        val batch = clock.advance(5.0f)
        assertEquals(0.05f, batch.clampedDelta, tol)
        assertEquals(3, batch.steps)
        assertEquals(0f, batch.alpha, tol)
    }

    @Test
    fun ignoresInvalidAndNegativeDeltas() {
        val clock = GameClock(fixedStepSeconds = 0.01f)
        assertEquals(0, clock.advance(-1f).steps)
        assertEquals(0, clock.advance(Float.NaN).steps)
        assertEquals(0, clock.advance(Float.POSITIVE_INFINITY).steps)
    }

    @Test
    fun engineLoopHandlesPauseResumeScaleAndTenThousandTicks() {
        var ticks = 0
        var renders = 0
        val loop = EngineLoop(
            clock = GameClock(fixedStepSeconds = 0.01f, maxFrameDeltaSeconds = 0.05f, maxStepsPerFrame = 5),
            onFixedUpdate = { ticks++ },
            onRender = { renders++ }
        )

        loop.pause()
        loop.stepFrame(0.02f)
        assertEquals(0, ticks)
        assertEquals(1, renders)

        loop.resume()
        loop.stepFrame(0.02f)
        assertEquals(2, ticks)
        assertEquals(2, renders)

        loop.timeScale = 0.5f
        loop.stepFrame(0.04f)
        assertEquals(4, ticks)

        loop.reset()
        repeat(10_000) {
            loop.stepFrame(0.01f)
        }
        assertEquals(10_000L, loop.totalTicks)
        assertEquals(100.0, loop.simTimeSeconds, 1e-3)
    }

    @Test
    fun gameClockSupportsHighTimeScaleWithoutDroppingTime() {
        val clock = GameClock(fixedStepSeconds = 0.01f, maxFrameDeltaSeconds = 0.05f, maxStepsPerFrame = 5)
        val batch = clock.advance(rawDeltaSeconds = 0.03f, timeScale = 4f)
        // 0.03 * 4 = 0.12s -> 12 fixed steps at 0.01s
        assertEquals(12, batch.steps)
        assertEquals(12L, clock.totalFixedSteps)
    }
}