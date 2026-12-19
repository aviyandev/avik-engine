package com.avik.engine.render.gles

import com.avik.engine.core.ports.CameraSnapshot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin math helpers for OpenGL ES 3.0 2D/2.5D rendering.
 * Matches ComposeSnapshotRenderer 1:1 (+X right, +Y down, +Z height subtracted from Y).
 */
internal object GlesMath {
    const val FLOATS_PER_VERTEX = 8 // x, y, u, v, r, g, b, a
    const val VERTICES_PER_QUAD = 4
    const val FLOATS_PER_QUAD = FLOATS_PER_VERTEX * VERTICES_PER_QUAD

    private const val DEG_TO_RAD = (PI / 180.0).toFloat()

    /**
     * Writes a column-major 4x4 orthographic view-projection matrix into [out] (length >= 16).
     */
    fun computeViewProjMatrix(
        camera: CameraSnapshot,
        surfaceWidthPx: Int,
        surfaceHeightPx: Int,
        out: FloatArray
    ) {
        val w = surfaceWidthPx.coerceAtLeast(1).toFloat()
        val h = surfaceHeightPx.coerceAtLeast(1).toFloat()
        val baseScale = if (camera.viewportWidth > 0f && camera.viewportHeight > 0f) {
            minOf(w / camera.viewportWidth, h / camera.viewportHeight)
        } else {
            1f
        }
        val pixelsPerUnit = (baseScale * camera.zoom).coerceAtLeast(0.0001f)
        val sxScale = (2f * pixelsPerUnit) / w
        val syScale = (-2f * pixelsPerUnit) / h // Negative flips Y-down world to Y-up NDC.

        val rad = camera.rotationDegrees * DEG_TO_RAD
        val c = cos(rad)
        val s = sin(rad)

        val m0 = c * sxScale
        val m1 = -s * syScale
        val m4 = s * sxScale
        val m5 = c * syScale

        out[0] = m0
        out[1] = m1
        out[2] = 0f
        out[3] = 0f

        out[4] = m4
        out[5] = m5
        out[6] = 0f
        out[7] = 0f

        out[8] = 0f
        out[9] = 0f
        out[10] = 1f
        out[11] = 0f

        out[12] = -(camera.position.x * m0 + camera.position.y * m4)
        out[13] = -(camera.position.x * m1 + camera.position.y * m5)
        out[14] = 0f
        out[15] = 1f
    }

    /**
     * Converts ARGB int + extra alpha multiplier to premultiplied RGBA floats into [out].
     */
    fun unpackPremultipliedColor(argb: Int, extraAlpha: Float = 1f, out: FloatArray) {
        val a = (((argb ushr 24) and 0xFF) / 255f) * extraAlpha.coerceIn(0f, 1f)
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        out[0] = r * a
        out[1] = g * a
        out[2] = b * a
        out[3] = a
    }

    fun writeQuad(
        buf: FloatArray,
        offset: Int,
        centerX: Float,
        drawY: Float,
        localLeft: Float,
        localTop: Float,
        localRight: Float,
        localBottom: Float,
        rotationDegrees: Float,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        colorRgba: FloatArray
    ) {
        val r = colorRgba[0]
        val g = colorRgba[1]
        val b = colorRgba[2]
        val a = colorRgba[3]

        val x0: Float
        val y0: Float
        val x1: Float
        val y1: Float
        val x2: Float
        val y2: Float
        val x3: Float
        val y3: Float

        if (rotationDegrees == 0f) {
            x0 = centerX + localLeft; y0 = drawY + localTop
            x1 = centerX + localRight; y1 = drawY + localTop
            x2 = centerX + localRight; y2 = drawY + localBottom
            x3 = centerX + localLeft; y3 = drawY + localBottom
        } else {
            val rad = rotationDegrees * DEG_TO_RAD
            val c = cos(rad)
            val s = sin(rad)
            x0 = centerX + localLeft * c - localTop * s
            y0 = drawY + localLeft * s + localTop * c
            x1 = centerX + localRight * c - localTop * s
            y1 = drawY + localRight * s + localTop * c
            x2 = centerX + localRight * c - localBottom * s
            y2 = drawY + localRight * s + localBottom * c
            x3 = centerX + localLeft * c - localBottom * s
            y3 = drawY + localLeft * s + localBottom * c
        }

        writeVertex(buf, offset, x0, y0, u0, v0, r, g, b, a)
        writeVertex(buf, offset + 8, x1, y1, u1, v0, r, g, b, a)
        writeVertex(buf, offset + 16, x2, y2, u1, v1, r, g, b, a)
        writeVertex(buf, offset + 24, x3, y3, u0, v1, r, g, b, a)
    }

    fun writeLineQuad(
        buf: FloatArray,
        offset: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        thickness: Float,
        u: Float,
        v: Float,
        colorRgba: FloatArray
    ): Boolean {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-8f) return false
        val invLen = 1f / sqrt(lenSq)
        val halfT = thickness.coerceAtLeast(0.5f) * 0.5f
        val nx = -dy * invLen * halfT
        val ny = dx * invLen * halfT

        val r = colorRgba[0]
        val g = colorRgba[1]
        val b = colorRgba[2]
        val a = colorRgba[3]

        writeVertex(buf, offset, x1 + nx, y1 + ny, u, v, r, g, b, a)
        writeVertex(buf, offset + 8, x2 + nx, y2 + ny, u, v, r, g, b, a)
        writeVertex(buf, offset + 16, x2 - nx, y2 - ny, u, v, r, g, b, a)
        writeVertex(buf, offset + 24, x1 - nx, y1 - ny, u, v, r, g, b, a)
        return true
    }

    private fun writeVertex(
        buf: FloatArray,
        o: Int,
        x: Float,
        y: Float,
        u: Float,
        v: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float
    ) {
        buf[o] = x
        buf[o + 1] = y
        buf[o + 2] = u
        buf[o + 3] = v
        buf[o + 4] = r
        buf[o + 5] = g
        buf[o + 6] = b
        buf[o + 7] = a
    }
}