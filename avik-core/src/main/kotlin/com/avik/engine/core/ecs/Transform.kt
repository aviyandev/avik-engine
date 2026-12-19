package com.avik.engine.core.ecs

import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3

/**
 * Shared spatial transform component in world space (+X right, +Y down, +Z height).
 * Lives in :avik-core so renderers and gameplay do not have to depend on physics.
 */
data class Transform(
    var position: Vec3 = Vec3.ZERO,
    var rotationDegrees: Float = 0f,
    var scale: Vec2 = Vec2.ONE
) : Component