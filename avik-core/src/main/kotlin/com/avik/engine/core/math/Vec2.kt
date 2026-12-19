package com.avik.engine.core.math

import kotlin.math.sqrt

/**
 * Immutable 2D world-space vector.
 * Convention: +X right, +Y down.
 */
data class Vec2(
    val x: Float = 0f,
    val y: Float = 0f
) {
    operator fun plus(other: Vec2): Vec2 = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2): Vec2 = Vec2(x - other.x, y - other.y)
    operator fun times(scalar: Float): Vec2 = Vec2(
        x = cleanZero(x * scalar),
        y = cleanZero(y * scalar)
    )
    operator fun unaryMinus(): Vec2 = Vec2(
        x = cleanZero(-x),
        y = cleanZero(-y)
    )

    operator fun div(scalar: Float): Vec2 {
        require(scalar != 0f) { "Cannot divide Vec2 by zero" }
        return Vec2(cleanZero(x / scalar), cleanZero(y / scalar))
    }

    fun lengthSquared(): Float = x * x + y * y
    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec2 {
        val lenSq = lengthSquared()
        if (lenSq <= EPSILON_SQ) return ZERO
        val len = sqrt(lenSq)
        return Vec2(x / len, y / len)
    }

    fun dot(other: Vec2): Float = x * other.x + y * other.y

    fun distanceSquaredTo(other: Vec2): Float {
        val dx = other.x - x
        val dy = other.y - y
        return dx * dx + dy * dy
    }

    fun distanceTo(other: Vec2): Float = sqrt(distanceSquaredTo(other))

    fun lerp(target: Vec2, t: Float): Vec2 = Vec2(
        x = x + (target.x - x) * t,
        y = y + (target.y - y) * t
    )

    fun toVec3(z: Float = 0f): Vec3 = Vec3(x, y, z)

    companion object {
        private const val EPSILON_SQ = 1e-12f

        private fun cleanZero(v: Float): Float = if (v == 0f) 0f else v

        val ZERO = Vec2(0f, 0f)
        val ONE = Vec2(1f, 1f)
        val RIGHT = Vec2(1f, 0f)
        val LEFT = Vec2(-1f, 0f)
        val DOWN = Vec2(0f, 1f)
        val UP = Vec2(0f, -1f)
    }
}