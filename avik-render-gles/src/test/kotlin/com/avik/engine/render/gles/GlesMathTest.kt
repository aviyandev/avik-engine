package com.avik.engine.render.gles

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.ports.CameraSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesMathTest {
    private val tol = 1e-4f

    private fun transform(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        Pair(m[0] * x + m[4] * y + m[12], m[1] * x + m[5] * y + m[13])

    @Test
    fun orthoMatrixMatchesViewportFitAndRotation() {
        val m = FloatArray(16)
        val cam = CameraSnapshot(
            position = Vec2(200f, 360f),
            zoom = 1f,
            rotationDegrees = 0f,
            viewportWidth = 400f,
            viewportHeight = 720f
        )
        GlesMath.computeViewProjMatrix(cam, surfaceWidthPx = 800, surfaceHeightPx = 1600, out = m)

        val (cx, cy) = transform(m, 200f, 360f)
        assertEquals(0f, cx, tol)
        assertEquals(0f, cy, tol)

        val (rx, _) = transform(m, 400f, 360f)
        assertEquals(1f, rx, tol)

        val (_, ty) = transform(m, 200f, 0f)
        val (_, by) = transform(m, 200f, 720f)
        assertTrue(ty > 0f && by < 0f)

        val rotatedCam = CameraSnapshot(position = Vec2.ZERO, zoom = 1f, rotationDegrees = 90f)
        GlesMath.computeViewProjMatrix(rotatedCam, surfaceWidthPx = 100, surfaceHeightPx = 100, out = m)
        val (rotX, rotY) = transform(m, 10f, 0f)
        assertEquals(0f, rotX, tol)
        assertTrue(rotY > 0f)
    }

    @Test
    fun premultipliedColorAndQuadWriterProduceExactVertices() {
        val rgba = FloatArray(4)
        GlesMath.unpackPremultipliedColor(0x80FF0080.toInt(), extraAlpha = 1f, out = rgba)
        assertEquals(128f / 255f, rgba[3], tol)
        assertEquals(rgba[3], rgba[0], tol)
        assertEquals(0f, rgba[1], tol)

        val buf = FloatArray(GlesMath.FLOATS_PER_QUAD)
        GlesMath.writeQuad(
            buf = buf,
            offset = 0,
            centerX = 100f,
            drawY = 50f,
            localLeft = -10f,
            localTop = -5f,
            localRight = 10f,
            localBottom = 5f,
            rotationDegrees = 0f,
            u0 = 0f,
            v0 = 0f,
            u1 = 1f,
            v1 = 1f,
            colorRgba = rgba
        )
        assertEquals(90f, buf[0], tol)   // TL.x
        assertEquals(45f, buf[1], tol)   // TL.y
        assertEquals(110f, buf[16], tol) // BR.x
        assertEquals(55f, buf[17], tol)  // BR.y

        assertTrue(GlesMath.writeLineQuad(buf, 0, 0f, 0f, 10f, 0f, 4f, 0.5f, 0.5f, rgba))
        assertEquals(2f, buf[1], tol)    // top edge offset +halfT
        assertEquals(-2f, buf[17], tol)  // bottom edge offset -halfT
    }

    @Test
    fun ringCursorAdvancesAndWrapsOnlyWhenFull() {
        val cursor = VboRingCursor(capacityBytes = 1000)
        assertFalse(cursor.reserve(400))
        assertEquals(0, cursor.lastOffsetBytes)

        assertFalse(cursor.reserve(400))
        assertEquals(400, cursor.lastOffsetBytes)

        assertTrue(cursor.reserve(400))
        assertEquals(0, cursor.lastOffsetBytes)
        assertEquals(400, cursor.writeOffsetBytes)

        cursor.reset()
        assertEquals(0, cursor.writeOffsetBytes)
    }
}