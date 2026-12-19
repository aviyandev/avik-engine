package com.avik.engine.input

import com.avik.engine.core.math.Vec2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputControllerTest {
    @Test
    fun tracksHoldEdgesAndPreservesQuickTapsBetweenTicks() {
        val input = InputController()

        input.setActionHeld("jump", true)
        val s1 = input.poll()
        assertTrue(s1.isHeld("jump"))
        assertTrue(s1.justPressed("jump"))
        assertFalse(s1.justReleased("jump"))

        val s2 = input.poll()
        assertTrue(s2.isHeld("jump"))
        assertFalse(s2.justPressed("jump"))

        input.setActionHeld("jump", false)
        val s3 = input.poll()
        assertFalse(s3.isHeld("jump"))
        assertTrue(s3.justReleased("jump"))

        // Quick tap down + up between ticks must still report justPressed.
        input.setActionHeld("fire", true)
        input.setActionHeld("fire", false)
        val s4 = input.poll()
        assertFalse(s4.isHeld("fire"))
        assertTrue(s4.justPressed("fire"))
        assertTrue(s4.justReleased("fire"))
    }

    @Test
    fun appliesDeadzoneClampsAxesAndClearsOnPause() {
        val input = InputController(defaultDeadzone = 0.1f)

        input.setAxis("move", Vec2(0.05f, 0.04f))
        assertEquals(Vec2.ZERO, input.poll().axis("move"))

        input.setAxis("move", Vec2(3f, 4f))
        val clamped = input.poll().axis("move")
        assertEquals(1f, clamped.length(), 1e-4f)

        input.setDigitalAxis("dpad", left = false, right = true, up = true, down = false)
        assertEquals(1f, input.poll().axis("dpad").length(), 1e-4f)

        input.setActionHeld("left", true)
        input.clear()
        val afterClear = input.poll()
        assertFalse(afterClear.isHeld("left"))
        assertEquals(Vec2.ZERO, afterClear.axis("dpad"))
    }

    @Test
    fun smoothDeadzoneRescalesGuardsNaNAndSupportsEmitReleases() {
        val input = InputController(defaultDeadzone = 0.2f)

        // Midpoint between 0.2 and 1.0 must map smoothly to 0.5.
        input.setAxis("move", Vec2(0.6f, 0f))
        assertEquals(0.5f, input.poll().axis("move").x, 1e-4f)

        // NaN deadzone falls back to defaultDeadzone (0.2), so 0.15 becomes zero.
        input.setAxis("move", Vec2(0.15f, 0f), deadzone = Float.NaN)
        assertEquals(Vec2.ZERO, input.poll().axis("move"))

        // Non-finite axis safely collapses to zero.
        input.setAxis("move", Vec2(Float.NaN, 1f))
        assertEquals(Vec2.ZERO, input.poll().axis("move"))

        input.setActionHeld("charge", true)
        input.poll() // consume initial pressed
        input.clear(emitReleases = true)
        val afterClear = input.poll()
        assertFalse(afterClear.isHeld("charge"))
        assertTrue(afterClear.justReleased("charge"))
    }
}