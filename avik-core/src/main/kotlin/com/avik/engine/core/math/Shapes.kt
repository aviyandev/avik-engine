package com.avik.engine.core.math

/**
 * Axis-aligned rectangle with top-left origin (x, y) in +X right, +Y down space.
 * contains() is boundary-inclusive; overlaps() is strict (touching edges do not overlap).
 */
data class Rect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
) {
    init {
        require(x.isFinite() && y.isFinite()) { "Rect origin must be finite, got ($x, $y)" }
        require(width.isFinite() && width >= 0f) { "Rect width must be finite and >= 0, got $width" }
        require(height.isFinite() && height >= 0f) { "Rect height must be finite and >= 0, got $height" }
    }

    val left: Float get() = x
    val top: Float get() = y
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    val centerX: Float get() = x + width * 0.5f
    val centerY: Float get() = y + height * 0.5f
    val center: Vec2 get() = Vec2(centerX, centerY)

    fun contains(px: Float, py: Float): Boolean =
        px in left..right && py in top..bottom

    fun contains(point: Vec2): Boolean = contains(point.x, point.y)

    fun overlaps(other: Rect): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun overlaps(circle: Circle): Boolean = circle.overlaps(this)

    companion object {
        fun fromCenter(cx: Float, cy: Float, width: Float, height: Float): Rect =
            Rect(cx - width * 0.5f, cy - height * 0.5f, width, height)
    }
}

/**
 * 2D circle shape.
 * contains() is boundary-inclusive; overlaps() is strict (touching edges do not overlap).
 */
data class Circle(
    val x: Float,
    val y: Float,
    val radius: Float
) {
    init {
        require(x.isFinite() && y.isFinite()) { "Circle center must be finite, got ($x, $y)" }
        require(radius.isFinite() && radius >= 0f) { "Circle radius must be finite and >= 0, got $radius" }
    }

    constructor(center: Vec2, radius: Float) : this(center.x, center.y, radius)

    val center: Vec2 get() = Vec2(x, y)

    fun contains(px: Float, py: Float): Boolean {
        val dx = px - x
        val dy = py - y
        return dx * dx + dy * dy <= radius * radius
    }

    fun contains(point: Vec2): Boolean = contains(point.x, point.y)

    fun overlaps(other: Circle): Boolean {
        val dx = other.x - x
        val dy = other.y - y
        val radiusSum = radius + other.radius
        return dx * dx + dy * dy < radiusSum * radiusSum
    }

    fun overlaps(rect: Rect): Boolean {
        val closestX = x.coerceIn(rect.left, rect.right)
        val closestY = y.coerceIn(rect.top, rect.bottom)
        val dx = x - closestX
        val dy = y - closestY
        return dx * dx + dy * dy < radius * radius
    }
}