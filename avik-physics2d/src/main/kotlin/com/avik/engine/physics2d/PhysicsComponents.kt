package com.avik.engine.physics2d

import com.avik.engine.core.ecs.Component
import com.avik.engine.core.math.Rect
import com.avik.engine.core.math.Vec2

object PhysicsLayers {
    const val DEFAULT: Int = 1
    const val ALL: Int = -1
}

enum class BodyType {
    STATIC,
    KINEMATIC,
    DYNAMIC
}

/**
 * Ground-plane collision shapes in world units.
 * Named separately from core math shapes to avoid import clashes.
 */
sealed interface ColliderShape {
    data class BoxShape(val width: Float, val height: Float) : ColliderShape {
        init {
            require(width.isFinite() && width > 0f) { "BoxShape width must be > 0, got $width" }
            require(height.isFinite() && height > 0f) { "BoxShape height must be > 0, got $height" }
        }
    }

    data class CircleShape(val radius: Float) : ColliderShape {
        init {
            require(radius.isFinite() && radius > 0f) { "CircleShape radius must be > 0, got $radius" }
        }
    }
}

/**
 * Centered at Transform.position.xy() + offset.
 * Mutual layer/mask matching is required for two colliders to interact.
 */
data class Collider2D(
    val shape: ColliderShape,
    var offset: Vec2 = Vec2.ZERO,
    var isTrigger: Boolean = false,
    var layer: Int = PhysicsLayers.DEFAULT,
    var mask: Int = PhysicsLayers.ALL,
    var enabled: Boolean = true
) : Component {
    fun canCollideWith(other: Collider2D): Boolean =
        (layer and other.mask) != 0 && (other.layer and mask) != 0

    fun bounds(worldPosition: Vec2): Rect {
        val cx = worldPosition.x + offset.x
        val cy = worldPosition.y + offset.y
        return when (shape) {
            is ColliderShape.BoxShape -> Rect.fromCenter(cx, cy, shape.width, shape.height)
            is ColliderShape.CircleShape -> Rect.fromCenter(cx, cy, shape.radius * 2f, shape.radius * 2f)
        }
    }
}

/**
 * Ground-plane 2D rigidbody (leaves Transform.position.z untouched for 2.5D height).
 */
data class Rigidbody2D(
    var bodyType: BodyType = BodyType.DYNAMIC,
    var velocity: Vec2 = Vec2.ZERO,
    var gravityScale: Float = 1f,
    var linearDamping: Float = 0f,
    var restitution: Float = 0f,
    var mass: Float = 1f,
    var maxSpeed: Float = Float.POSITIVE_INFINITY,
    var isGrounded: Boolean = false
) : Component {
    init {
        require(mass.isFinite() && mass > 0f) { "mass must be > 0, got $mass" }
        require(restitution.isFinite() && restitution in 0f..1f) {
            "restitution must be in 0..1, got $restitution"
        }
        require(linearDamping.isFinite() && linearDamping >= 0f) {
            "linearDamping must be >= 0, got $linearDamping"
        }
        require(maxSpeed > 0f && !maxSpeed.isNaN()) {
            "maxSpeed must be > 0 or +Infinity, got $maxSpeed"
        }
    }

    fun applyImpulse(impulse: Vec2) {
        if (!impulse.x.isFinite() || !impulse.y.isFinite()) return
        if (bodyType == BodyType.DYNAMIC) {
            velocity += impulse / mass
        }
    }
}