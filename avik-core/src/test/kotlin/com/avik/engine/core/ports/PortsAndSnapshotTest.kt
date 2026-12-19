package com.avik.engine.core.ports

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortsAndSnapshotTest {
    @Test
    fun snapshotSortsByLayerThenGroundYThenTieBreakerAndStaysImmutable() {
        val builder = RenderSnapshotBuilder()
        val c1 = RenderCommand.Circle(Vec3(0f, 50f, 0f), radius = 4f, layer = 1, tieBreaker = 2L)
        val c2 = RenderCommand.Sprite("hero", Vec3(0f, 50f, 10f), width = 10f, height = 10f, layer = 1, tieBreaker = 1L)
        val bg = RenderCommand.Rect(Vec3(0f, 200f, 0f), width = 100f, height = 100f, layer = 0, tieBreaker = 0L)
        val back = RenderCommand.Circle(Vec3(0f, 20f, 0f), radius = 4f, layer = 1, tieBreaker = 0L)

        builder.add(c1)
        builder.add(c2)
        builder.add(bg)
        builder.add(back)

        val snapshot = builder.build(frameId = 7L, simTimeSeconds = 1.25, alpha = 0.5f)
        builder.clear()

        assertEquals(listOf(bg, back, c2, c1), snapshot.commands)
        assertEquals(7L, snapshot.frameId)
    }

    @Test
    fun inputStateQueriesWorkCleanly() {
        val input = InputState(
            axes = mapOf("move" to Vec2(1f, 0f)),
            heldActions = setOf("fire"),
            pressedActions = setOf("jump"),
            releasedActions = setOf("dash")
        )
        assertEquals(Vec2(1f, 0f), input.axis("move"))
        assertEquals(Vec2.ZERO, input.axis("missing"))
        assertTrue(input.isHeld("fire"))
        assertTrue(input.justPressed("jump"))
        assertTrue(input.justReleased("dash"))
        assertFalse(input.isHeld("jump"))
    }
}