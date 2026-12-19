package com.avik.engine.physics2d

import com.avik.engine.core.ecs.EntityId
import com.avik.engine.core.event.GameEvent
import com.avik.engine.core.math.Vec2

enum class CollisionPhase {
    ENTER,
    STAY,
    EXIT
}

/**
 * Contact result where normal strictly points from entityA toward entityB.
 */
data class CollisionManifold(
    val normal: Vec2,
    val depth: Float
)

/**
 * Canonicalized entity pair (a.packed <= b.packed) so (A, B) and (B, A) share one key.
 */
data class EntityPair(
    val a: EntityId,
    val b: EntityId
) {
    companion object {
        fun of(first: EntityId, second: EntityId): EntityPair =
            if (first.packed <= second.packed) EntityPair(first, second) else EntityPair(second, first)
    }
}

/**
 * Emitted by PhysicsSystem2D via World.events.
 * normal points from entityA toward entityB; use pushDirectionFor(entity) to separate a body.
 */
data class CollisionEvent(
    val phase: CollisionPhase,
    val entityA: EntityId,
    val entityB: EntityId,
    val isTrigger: Boolean,
    val normal: Vec2,
    val depth: Float
) : GameEvent {
    fun involves(entity: EntityId): Boolean = entity == entityA || entity == entityB

    fun other(entity: EntityId): EntityId? = when (entity) {
        entityA -> entityB
        entityB -> entityA
        else -> null
    }

    fun pushDirectionFor(entity: EntityId): Vec2 = when (entity) {
        entityA -> -normal
        entityB -> normal
        else -> Vec2.ZERO
    }
}