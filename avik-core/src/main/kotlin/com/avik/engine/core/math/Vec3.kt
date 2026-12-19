package com.avik.engine.core.math

import kotlin.math.sqrt

/**
 * Immutable 3D world-space vector for 2D -> 2.5D -> 3D compatibility.
 * Convention: +X right, +Y down (ground plane), +Z height/elevation.
 */
data class Vec3(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f
) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)
    operator fun unaryMinus(): Vec3 = Vec3(
        x = if (x == 0f) 0f else -x,
        y = if (y == 0f) 0f else -y,
        z = if (z == 0f) 0f else -z
    )

    operator fun div(scalar: Float): Vec3 {
        require(scalar != 0f) { "Cannot divide Vec3 by zero" }
        return Vec3(x / scalar, y / scalar, z / scalar)
    }

    fun lengthSquared(): Float = x * x + y * y + z * z
    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec3 {
        val lenSq = lengthSquared()
        if (lenSq <= EPSILON_SQ) return ZERO
        val len = sqrt(lenSq)
        return Vec3(x / len, y / len, z / len)
    }

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun distanceSquaredTo(other: Vec3): Float {
        val dx = other.x - x
        val dy = other.y - y
        val dz = other.z - z
        return dx * dx + dy * dy + dz * dz
    }

    fun distanceTo(other: Vec3): Float = sqrt(distanceSquaredTo(other))

    fun lerp(target: Vec3, t: Float): Vec3 = Vec3(
        x = x + (target.x - x) * t,
        y = y + (target.y - y) * t,
        z = z + (target.z - z) * t
    )

    fun xy(): Vec2 = Vec2(x, y)

    companion object {
        private const val EPSILON_SQ = 1e-12f

        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val HEIGHT_UP = Vec3(0f, 0f, 1f)
    }
}