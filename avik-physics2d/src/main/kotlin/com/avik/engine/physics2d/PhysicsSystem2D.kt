package com.avik.engine.physics2d

import com.avik.engine.core.ecs.EntityId
import com.avik.engine.core.ecs.GameSystem
import com.avik.engine.core.ecs.SystemContext
import com.avik.engine.core.ecs.Transform
import com.avik.engine.core.ecs.World
import com.avik.engine.core.math.Vec2
import kotlin.math.exp

/**
 * Default gravity is Vec2.ZERO so top-down/space games stay neutral.
 * For side-scrolling platformers, pass e.g. PhysicsConfig(gravity = Vec2(0f, 980f)).
 */
data class PhysicsConfig(
    val gravity: Vec2 = Vec2.ZERO,
    val cellSize: Float = 64f,
    val positionSlop: Float = 0.01f,
    val groundedNormalThreshold: Float = 0.5f,
    val emitStayEvents: Boolean = true,
    val allowDynamicGround: Boolean = false
) {
    init {
        require(gravity.x.isFinite() && gravity.y.isFinite()) {
            "gravity must be finite, got $gravity"
        }
        require(cellSize.isFinite() && cellSize > 0f) {
            "cellSize must be finite and > 0, got $cellSize"
        }
        require(positionSlop.isFinite() && positionSlop >= 0f) {
            "positionSlop must be finite and >= 0, got $positionSlop"
        }
        require(groundedNormalThreshold.isFinite() && groundedNormalThreshold in 0f..1f) {
            "groundedNormalThreshold must be in 0..1, got $groundedNormalThreshold"
        }
    }
}

/**
 * Ground-plane 2D physics simulation & collision lifecycle system.
 * Reassigning [config] with a new cellSize automatically rebuilds the spatial grid.
 */
class PhysicsSystem2D(
    config: PhysicsConfig = PhysicsConfig()
) : GameSystem {

    private class ActiveBody(
        val id: EntityId,
        val transform: Transform,
        val collider: Collider2D,
        val body: Rigidbody2D?
    )

    private data class ContactRecord(
        val pair: EntityPair,
        val isTrigger: Boolean,
        val normal: Vec2,
        val depth: Float
    )

    var config: PhysicsConfig = config
        set(value) {
            if (value.cellSize != field.cellSize) {
                grid = SpatialHashGrid(cellSize = value.cellSize)
            }
            field = value
        }

    private var grid = SpatialHashGrid(cellSize = config.cellSize)
    internal val currentGridCellSize: Float get() = grid.cellSize

    private var previousContacts = HashMap<EntityPair, ContactRecord>()
    private var currentContacts = HashMap<EntityPair, ContactRecord>()

    override fun update(context: SystemContext, deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f) return
        val world = context.world

        integrateBodies(world, deltaSeconds)
        val entries = gatherActiveColliders(world)

        currentContacts.clear()
        if (entries.size >= 2) {
            grid.clear()
            for (i in entries.indices) {
                val entry = entries[i]
                grid.insert(i, entry.collider.bounds(entry.transform.position.xy()))
            }

            grid.forEachCandidatePair(entries.size) { idxA, idxB ->
                processPair(entries[idxA], entries[idxB])
            }
        }

        emitLifecycleEvents(context)

        val swap = previousContacts
        previousContacts = currentContacts
        currentContacts = swap
        currentContacts.clear()
    }

    override fun onDetach(world: World) {
        previousContacts.clear()
        currentContacts.clear()
        grid.clear()
    }

    private fun integrateBodies(world: World, dt: Float) {
        world.forEach<Transform, Rigidbody2D> { _, transform, body ->
            body.isGrounded = false

            if (body.bodyType == BodyType.DYNAMIC) {
                body.velocity += config.gravity * (body.gravityScale * dt)
                if (body.linearDamping > 0f) {
                    val dampingFactor = exp(-body.linearDamping * dt).coerceIn(0f, 1f)
                    body.velocity *= dampingFactor
                }
                if (body.maxSpeed.isFinite()) {
                    val speedSq = body.velocity.lengthSquared()
                    if (speedSq > body.maxSpeed * body.maxSpeed) {
                        body.velocity = body.velocity.normalized() * body.maxSpeed
                    }
                }
            }

            if (body.bodyType != BodyType.STATIC && body.velocity != Vec2.ZERO) {
                val delta = body.velocity * dt
                transform.position = transform.position + delta.toVec3(0f)
            }
        }
    }

    private fun gatherActiveColliders(world: World): List<ActiveBody> {
        val ids = world.entitiesWith(Transform::class, Collider2D::class)
        val result = ArrayList<ActiveBody>(ids.size)
        for (id in ids) {
            val collider = world.get<Collider2D>(id) ?: continue
            if (!collider.enabled) continue
            val transform = world.get<Transform>(id) ?: continue
            val body = world.get<Rigidbody2D>(id)
            result.add(ActiveBody(id, transform, collider, body))
        }
        return result
    }

    private fun processPair(first: ActiveBody, second: ActiveBody) {
        if (!first.collider.canCollideWith(second.collider)) return

        val isTriggerPair = first.collider.isTrigger || second.collider.isTrigger
        val firstStatic = first.body == null || first.body.bodyType == BodyType.STATIC
        val secondStatic = second.body == null || second.body.bodyType == BodyType.STATIC
        if (firstStatic && secondStatic && !isTriggerPair) return

        // Canonical order without allocating a Pair.
        val a: ActiveBody
        val b: ActiveBody
        if (first.id.packed <= second.id.packed) {
            a = first
            b = second
        } else {
            a = second
            b = first
        }

        val manifold = CollisionMath.testOverlap(
            a.transform.position.xy(),
            a.collider,
            b.transform.position.xy(),
            b.collider
        ) ?: return

        val pair = EntityPair(a.id, b.id)
        currentContacts[pair] = ContactRecord(pair, isTriggerPair, manifold.normal, manifold.depth)

        if (!isTriggerPair) {
            resolveSolidContact(a, b, manifold)
        }
    }

    private fun resolveSolidContact(a: ActiveBody, b: ActiveBody, manifold: CollisionManifold) {
        val bodyA = a.body
        val bodyB = b.body
        val invMassA = if (bodyA?.bodyType == BodyType.DYNAMIC) 1f / bodyA.mass else 0f
        val invMassB = if (bodyB?.bodyType == BodyType.DYNAMIC) 1f / bodyB.mass else 0f
        val invMassSum = invMassA + invMassB

        // Only dynamic bodies resting on static/kinematic support become grounded by default.
        val threshold = config.groundedNormalThreshold
        val bIsSupport = config.allowDynamicGround ||
            bodyB == null ||
            bodyB.bodyType != BodyType.DYNAMIC
        val aIsSupport = config.allowDynamicGround ||
            bodyA == null ||
            bodyA.bodyType != BodyType.DYNAMIC

        if (bodyA != null && bodyA.bodyType == BodyType.DYNAMIC && bIsSupport && manifold.normal.y > threshold) {
            bodyA.isGrounded = true
        }
        if (bodyB != null && bodyB.bodyType == BodyType.DYNAMIC && aIsSupport && manifold.normal.y < -threshold) {
            bodyB.isGrounded = true
        }

        if (invMassSum <= 0f) return

        val correctionDepth = (manifold.depth - config.positionSlop).coerceAtLeast(0f)
        if (correctionDepth > 0f) {
            val correction = manifold.normal * correctionDepth
            if (invMassA > 0f) {
                a.transform.position =
                    a.transform.position - (correction * (invMassA / invMassSum)).toVec3(0f)
            }
            if (invMassB > 0f) {
                b.transform.position =
                    b.transform.position + (correction * (invMassB / invMassSum)).toVec3(0f)
            }
        }

        val velA = bodyA?.velocity ?: Vec2.ZERO
        val velB = bodyB?.velocity ?: Vec2.ZERO
        val velAlongNormal = (velB - velA).dot(manifold.normal)
        if (velAlongNormal >= 0f) return

        val restitution = maxOf(bodyA?.restitution ?: 0f, bodyB?.restitution ?: 0f)
        val impulseScalar = -(1f + restitution) * velAlongNormal / invMassSum
        val impulse = manifold.normal * impulseScalar

        if (bodyA != null && invMassA > 0f) {
            bodyA.velocity = bodyA.velocity - impulse * invMassA
        }
        if (bodyB != null && invMassB > 0f) {
            bodyB.velocity = bodyB.velocity + impulse * invMassB
        }
    }

    private fun emitLifecycleEvents(context: SystemContext) {
        for ((pair, record) in currentContacts) {
            val phase = if (pair in previousContacts) {
                if (!config.emitStayEvents) continue
                CollisionPhase.STAY
            } else {
                CollisionPhase.ENTER
            }
            context.events.emit(
                CollisionEvent(
                    phase = phase,
                    entityA = pair.a,
                    entityB = pair.b,
                    isTrigger = record.isTrigger,
                    normal = record.normal,
                    depth = record.depth
                )
            )
        }

        for ((pair, prev) in previousContacts) {
            if (pair !in currentContacts) {
                context.events.emit(
                    CollisionEvent(
                        phase = CollisionPhase.EXIT,
                        entityA = pair.a,
                        entityB = pair.b,
                        isTrigger = prev.isTrigger,
                        normal = prev.normal,
                        depth = 0f
                    )
                )
            }
        }
    }
}