package com.avik.engine.core.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MathAndShapesTest {
    private val tol = 1e-5f

    @Test
    fun vec2OperationsWork() {
        val a = Vec2(3f, 4f)
        assertEquals(5f, a.length(), tol)
        assertEquals(Vec2(0.6f, 0.8f), a.normalized())
        assertEquals(Vec2.ZERO, Vec2.ZERO.normalized())
        assertEquals(Vec2(4f, 6f), Vec2(1f, 2f) + Vec2(3f, 4f))
        assertEquals(Vec2(3f, 4f), Vec2(5f, 7f) - Vec2(2f, 3f))
        assertEquals(Vec2(4f, 6f), Vec2(2f, 3f) * 2f)
        assertEquals(0f, Vec2(1f, 0f).dot(Vec2(0f, 1f)), tol)
        assertEquals(Vec2(2.5f, 5f), Vec2.ZERO.lerp(Vec2(10f, 20f), 0.25f))
    }

    @Test
    fun vec3PreservesHeightAxis() {
        val p = Vec3(3f, 4f, 0f)
        assertEquals(Vec2(3f, 4f), p.xy())
        assertEquals(Vec3.HEIGHT_UP, Vec3(0f, 0f, 5f).normalized())
        assertEquals(Vec3(1f, 2f, 3f), Vec2(1f, 2f).toVec3(3f))
    }

    @Test
    fun shapesContainsAndOverlapsAreConsistent() {
        val rect = Rect.fromCenter(10f, 20f, 4f, 6f)
        assertEquals(8f, rect.left, tol)
        assertEquals(17f, rect.top, tol)
        assertEquals(12f, rect.right, tol)
        assertEquals(23f, rect.bottom, tol)

        val unit = Rect(0f, 0f, 10f, 10f)
        assertTrue(unit.contains(10f, 10f))
        assertFalse(unit.overlaps(Rect(10f, 0f, 10f, 10f)))
        assertTrue(unit.overlaps(Rect(9f, 5f, 10f, 10f)))

        val c = Circle(0f, 0f, 5f)
        assertFalse(c.overlaps(Circle(10f, 0f, 5f)))
        assertTrue(c.overlaps(Circle(9f, 0f, 5f)))

        assertFalse(unit.overlaps(Circle(15f, 5f, 5f)))
        assertTrue(unit.overlaps(Circle(14f, 5f, 5f)))

        // Negative zero normalization on Vec2 / Vec3
        assertEquals(Vec2.ZERO, Vec2.ZERO * -1f)
        assertEquals(Vec2.ZERO, Vec2.ZERO / -2f)
        assertEquals(Vec3.ZERO, Vec3.ZERO * -1f)
        assertEquals(Vec3.ZERO, Vec3.ZERO / -2f)

        // Non-finite shapes rejected
        var rejectedRect = false
        try {
            Rect(Float.NaN, 0f, 10f, 10f)
        } catch (_: IllegalArgumentException) {
            rejectedRect = true
        }
        assertTrue(rejectedRect)

        var rejectedCircle = false
        try {
            Circle(0f, 0f, Float.POSITIVE_INFINITY)
        } catch (_: IllegalArgumentException) {
            rejectedCircle = true
        }
        assertTrue(rejectedCircle)
    }
}