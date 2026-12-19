package com.avik.engine.physics2d

import com.avik.engine.core.math.Vec2
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Narrow-phase collision math on the (x, y) ground plane.
 * Touching edges do not overlap (strict inequality).
 * Returned normal always points from A toward B.
 */
object CollisionMath {
    private const val EPSILON_SQ = 1e-12f

    fun testOverlap(
        posA: Vec2,
        colA: Collider2D,
        posB: Vec2,
        colB: Collider2D
    ): CollisionManifold? {
        val cA = posA + colA.offset
        val cB = posB + colB.offset
        val shapeA = colA.shape
        val shapeB = colB.shape

        return when {
            shapeA is ColliderShape.BoxShape && shapeB is ColliderShape.BoxShape ->
                testBoxBox(cA, shapeA, cB, shapeB)
            shapeA is ColliderShape.CircleShape && shapeB is ColliderShape.CircleShape ->
                testCircleCircle(cA, shapeA, cB, shapeB)
            shapeA is ColliderShape.CircleShape && shapeB is ColliderShape.BoxShape ->
                testCircleBox(cA, shapeA, cB, shapeB)
            shapeA is ColliderShape.BoxShape && shapeB is ColliderShape.CircleShape ->
                testCircleBox(cB, shapeB, cA, shapeA)?.let { m ->
                    CollisionManifold(-m.normal, m.depth)
                }
            else -> null
        }
    }

    private fun testBoxBox(
        cA: Vec2,
        a: ColliderShape.BoxShape,
        cB: Vec2,
        b: ColliderShape.BoxShape
    ): CollisionManifold? {
        val dx = cB.x - cA.x
        val dy = cB.y - cA.y
        val overlapX = (a.width + b.width) * 0.5f - abs(dx)
        if (overlapX <= 0f) return null

        val overlapY = (a.height + b.height) * 0.5f - abs(dy)
        if (overlapY <= 0f) return null

        return if (overlapX < overlapY) {
            CollisionManifold(
                normal = if (dx >= 0f) Vec2.RIGHT else Vec2.LEFT,
                depth = overlapX
            )
        } else {
            CollisionManifold(
                normal = if (dy >= 0f) Vec2.DOWN else Vec2.UP,
                depth = overlapY
            )
        }
    }

    private fun testCircleCircle(
        cA: Vec2,
        a: ColliderShape.CircleShape,
        cB: Vec2,
        b: ColliderShape.CircleShape
    ): CollisionManifold? {
        val dx = cB.x - cA.x
        val dy = cB.y - cA.y
        val rSum = a.radius + b.radius
        val distSq = dx * dx + dy * dy
        if (distSq >= rSum * rSum) return null

        if (distSq <= EPSILON_SQ) {
            return CollisionManifold(Vec2.RIGHT, rSum)
        }
        val dist = sqrt(distSq)
        return CollisionManifold(
            Vec2(cleanZero(dx / dist), cleanZero(dy / dist)),
            rSum - dist
        )
    }

    private fun testCircleBox(
        circleCenter: Vec2,
        circle: ColliderShape.CircleShape,
        boxCenter: Vec2,
        box: ColliderShape.BoxShape
    ): CollisionManifold? {
        val halfW = box.width * 0.5f
        val halfH = box.height * 0.5f
        val localX = circleCenter.x - boxCenter.x
        val localY = circleCenter.y - boxCenter.y

        val closestX = localX.coerceIn(-halfW, halfW)
        val closestY = localY.coerceIn(-halfH, halfH)
        val diffX = localX - closestX
        val diffY = localY - closestY
        val distSq = diffX * diffX + diffY * diffY
        val r = circle.radius

        if (distSq > EPSILON_SQ) {
            if (distSq >= r * r) return null
            val dist = sqrt(distSq)
            // diff points box -> circle, so negate to point circle (A) -> box (B).
            return CollisionManifold(
                Vec2(cleanZero(-diffX / dist), cleanZero(-diffY / dist)),
                r - dist
            )
        }

        // Circle center lies inside (or exactly on the edge of) the box.
        val penX = halfW - abs(localX)
        val penY = halfH - abs(localY)
        return if (penX < penY) {
            CollisionManifold(
                normal = if (localX >= 0f) Vec2.LEFT else Vec2.RIGHT,
                depth = penX + r
            )
        } else {
            CollisionManifold(
                normal = if (localY >= 0f) Vec2.UP else Vec2.DOWN,
                depth = penY + r
            )
        }
    }

    private fun cleanZero(value: Float): Float = if (value == 0f) 0f else value
}