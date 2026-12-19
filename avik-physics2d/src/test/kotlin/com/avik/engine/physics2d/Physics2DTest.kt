package com.avik.engine.physics2d

import com.avik.engine.core.ecs.Transform
import com.avik.engine.core.ecs.World
import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Physics2DTest {
    private val tol = 1e-3f

    @Test
    fun narrowPhaseHandlesAllShapesAndNormalsCorrectly() {
        val boxA = Collider2D(ColliderShape.BoxShape(10f, 10f))
        val boxB = Collider2D(ColliderShape.BoxShape(10f, 10f))
        assertNull(CollisionMath.testOverlap(Vec2(0f, 0f), boxA, Vec2(10f, 0f), boxB))

        val hitX = CollisionMath.testOverlap(Vec2(0f, 0f), boxA, Vec2(8f, 0f), boxB)
        assertNotNull(hitX)
        assertEquals(Vec2.RIGHT, hitX!!.normal)
        assertEquals(2f, hitX.depth, tol)

        val hitY = CollisionMath.testOverlap(Vec2(0f, 0f), boxA, Vec2(0f, 7f), boxB)
        assertEquals(Vec2.DOWN, hitY!!.normal)
        assertEquals(3f, hitY.depth, tol)

        val circleA = Collider2D(ColliderShape.CircleShape(5f))
        val circleB = Collider2D(ColliderShape.CircleShape(5f))
        assertNull(CollisionMath.testOverlap(Vec2(0f, 0f), circleA, Vec2(10f, 0f), circleB))
        val ccHit = CollisionMath.testOverlap(Vec2(0f, 0f), circleA, Vec2(0f, 0f), circleB)
        assertEquals(10f, ccHit!!.depth, tol)

        val wideBox = Collider2D(ColliderShape.BoxShape(20f, 20f))
        val cbHit = CollisionMath.testOverlap(Vec2(0f, 0f), circleA, Vec2(14f, 0f), wideBox)
        assertEquals(Vec2.RIGHT, cbHit!!.normal)
        assertEquals(1f, cbHit.depth, tol)

        val bcHit = CollisionMath.testOverlap(Vec2(14f, 0f), wideBox, Vec2(0f, 0f), circleA)
        assertEquals(Vec2.LEFT, bcHit!!.normal)
        assertEquals(1f, bcHit.depth, tol)

        // Circle center strictly inside box pushes out nearest face.
        val insideHit = CollisionMath.testOverlap(Vec2(6f, 0f), circleA, Vec2(0f, 0f), wideBox)
        assertEquals(Vec2.LEFT, insideHit!!.normal)
        assertEquals(9f, insideHit.depth, tol)
    }

    @Test
    fun dynamicBodyLandsOnFloorSetsGroundedAndKeepsHeightZ() {
        val world = World()
        world.addSystem(PhysicsSystem2D(PhysicsConfig(gravity = Vec2(0f, 1000f))))

        val floor = world.spawn(
            Transform(Vec3(0f, 100f, 0f)),
            Collider2D(ColliderShape.BoxShape(200f, 20f)),
            Rigidbody2D(bodyType = BodyType.STATIC)
        )
        val player = world.spawn(
            Transform(Vec3(0f, 0f, 12f)),
            Collider2D(ColliderShape.BoxShape(20f, 20f)),
            Rigidbody2D(bodyType = BodyType.DYNAMIC, restitution = 0f)
        )

        repeat(60) { world.step(1f / 60f) }

        val floorPos = world.get<Transform>(floor)!!.position
        val playerPos = world.get<Transform>(player)!!.position
        val playerBody = world.get<Rigidbody2D>(player)!!

        assertEquals(100f, floorPos.y, tol)
        assertEquals(80f, playerPos.y, 0.05f)
        assertEquals(12f, playerPos.z, tol)
        assertEquals(0f, playerBody.velocity.y, 0.1f)
        assertTrue(playerBody.isGrounded)
    }

    @Test
    fun bounceRestitutionAndEqualMassDynamicSplitWork() {
        val world = World()
        world.addSystem(PhysicsSystem2D(PhysicsConfig(gravity = Vec2.ZERO, positionSlop = 0f)))

        val a = world.spawn(
            Transform(Vec3(0f, 0f, 0f)),
            Collider2D(ColliderShape.BoxShape(10f, 10f)),
            Rigidbody2D(bodyType = BodyType.DYNAMIC, velocity = Vec2(50f, 0f), restitution = 1f)
        )
        val b = world.spawn(
            Transform(Vec3(8f, 0f, 0f)),
            Collider2D(ColliderShape.BoxShape(10f, 10f)),
            Rigidbody2D(bodyType = BodyType.DYNAMIC, velocity = Vec2(-50f, 0f), restitution = 1f)
        )

        world.step(0.001f)

        val posA = world.get<Transform>(a)!!.position.x
        val posB = world.get<Transform>(b)!!.position.x
        val velA = world.get<Rigidbody2D>(a)!!.velocity.x
        val velB = world.get<Rigidbody2D>(b)!!.velocity.x

        assertEquals(10f, posB - posA, 0.01f)
        assertTrue(velA < 0f)
        assertTrue(velB > 0f)
    }

    @Test
    fun lifecycleEventsEmitEnterStayExitAndHandleGenerationalReuse() {
        val world = World()
        world.addSystem(PhysicsSystem2D())

        val phases = mutableListOf<Pair<EntityPair, CollisionPhase>>()
        world.events.subscribe<CollisionEvent> { event ->
            phases.add(EntityPair.of(event.entityA, event.entityB) to event.phase)
        }

        val player = world.spawn(
            Transform(Vec3(0f, 0f, 0f)),
            Collider2D(ColliderShape.BoxShape(20f, 20f)),
            Rigidbody2D(bodyType = BodyType.KINEMATIC)
        )
        val coin = world.spawn(
            Transform(Vec3(100f, 0f, 0f)),
            Collider2D(ColliderShape.CircleShape(10f), isTrigger = true)
        )

        // Separate -> no events
        world.step(1f / 60f)
        assertTrue(phases.isEmpty())

        // Enter
        world.get<Transform>(coin)!!.position = Vec3(10f, 0f, 0f)
        world.step(1f / 60f)
        assertEquals(listOf(CollisionPhase.ENTER), phases.map { it.second })

        // Stay
        world.step(1f / 60f)
        assertEquals(listOf(CollisionPhase.ENTER, CollisionPhase.STAY), phases.map { it.second })

        // Destroy coin and immediately spawn a replacement at the same overlapping spot
        val oldPair = EntityPair.of(player, coin)
        world.destroyEntity(coin)
        val coin2 = world.spawn(
            Transform(Vec3(10f, 0f, 0f)),
            Collider2D(ColliderShape.CircleShape(10f), isTrigger = true)
        )
        val newPair = EntityPair.of(player, coin2)

        world.step(1f / 60f)
        assertTrue(phases.contains(newPair to CollisionPhase.ENTER))
        assertTrue(phases.contains(oldPair to CollisionPhase.EXIT))

        // Move replacement away -> Exit
        world.get<Transform>(coin2)!!.position = Vec3(100f, 0f, 0f)
        world.step(1f / 60f)
        assertEquals(newPair to CollisionPhase.EXIT, phases.last())
    }

    @Test
    fun layerMaskFilteringRequiresMutualMatch() {
        val playerLayer = 1 shl 0
        val allyLayer = 1 shl 1
        val enemyLayer = 1 shl 2

        val world = World()
        world.addSystem(PhysicsSystem2D())
        val hits = mutableListOf<CollisionEvent>()
        world.events.subscribe<CollisionEvent> { hits.add(it) }

        val player = world.spawn(
            Transform(Vec3.ZERO),
            Collider2D(ColliderShape.CircleShape(10f), layer = playerLayer, mask = enemyLayer, isTrigger = true)
        )
        world.spawn(
            Transform(Vec3.ZERO),
            Collider2D(ColliderShape.CircleShape(10f), layer = allyLayer, mask = playerLayer, isTrigger = true)
        )
        val enemy = world.spawn(
            Transform(Vec3.ZERO),
            Collider2D(ColliderShape.CircleShape(10f), layer = enemyLayer, mask = playerLayer, isTrigger = true)
        )

        world.step(1f / 60f)
        assertEquals(1, hits.size)
        assertTrue(hits[0].involves(player) && hits[0].involves(enemy))
        assertFalse(hits[0].normal.lengthSquared().isNaN())
    }

    @Test
    fun spatialGridHandlesOversizedFloorAndManyMovingBodies() {
        val world = World()
        world.addSystem(PhysicsSystem2D(PhysicsConfig(gravity = Vec2(0f, 600f), cellSize = 32f)))

        // Spans far more than 64 grid cells -> exercises oversized fallback path.
        world.spawn(
            Transform(Vec3(0f, 300f, 0f)),
            Collider2D(ColliderShape.BoxShape(5_000f, 40f)),
            Rigidbody2D(bodyType = BodyType.STATIC)
        )

        val bodies = List(200) { i ->
            world.spawn(
                Transform(Vec3(i * 15f - 1500f, (i % 5) * 10f, 0f)),
                Collider2D(ColliderShape.CircleShape(6f)),
                Rigidbody2D(bodyType = BodyType.DYNAMIC)
            )
        }

        repeat(90) { world.step(1f / 60f) }

        val allSupported = bodies.all { id ->
            val y = world.get<Transform>(id)!!.position.y
            y <= 280f
        }
        assertTrue(allSupported)
    }

    @Test
    fun reassigningConfigRebuildsSpatialGridAndMidAirDynamicDoesNotGround() {
        val physics = PhysicsSystem2D(PhysicsConfig(gravity = Vec2(0f, 500f), cellSize = 64f))
        assertEquals(64f, physics.currentGridCellSize, tol)

        physics.config = physics.config.copy(cellSize = 128f)
        assertEquals(128f, physics.currentGridCellSize, tol)

        val world = World()
        world.addSystem(physics)
        val top = world.spawn(
            Transform(Vec3(0f, 0f, 0f)),
            Collider2D(ColliderShape.BoxShape(20f, 20f)),
            Rigidbody2D(bodyType = BodyType.DYNAMIC)
        )
        world.spawn(
            Transform(Vec3(0f, 18f, 0f)),
            Collider2D(ColliderShape.BoxShape(20f, 20f)),
            Rigidbody2D(bodyType = BodyType.DYNAMIC)
        )

        world.step(1f / 60f)
        assertFalse(world.get<Rigidbody2D>(top)!!.isGrounded)
    }

    @Test
    fun exponentialDampingIsFrameRateIndependentAndNonFiniteImpulsesIgnored() {
        val world30 = World()
        world30.addSystem(PhysicsSystem2D(PhysicsConfig(gravity = Vec2.ZERO)))
        val body30 = Rigidbody2D(bodyType = BodyType.DYNAMIC, velocity = Vec2(100f, 0f), linearDamping = 3f)
        world30.spawn(Transform(Vec3.ZERO), body30)
        world30.step(1f / 30f)

        val world60 = World()
        world60.addSystem(PhysicsSystem2D(PhysicsConfig(gravity = Vec2.ZERO)))
        val body60 = Rigidbody2D(bodyType = BodyType.DYNAMIC, velocity = Vec2(100f, 0f), linearDamping = 3f)
        world60.spawn(Transform(Vec3.ZERO), body60)
        world60.step(1f / 60f)
        world60.step(1f / 60f)

        assertEquals(body30.velocity.x, body60.velocity.x, 1e-3f)

        val prevVel = body60.velocity
        body60.applyImpulse(Vec2(Float.NaN, 10f))
        body60.applyImpulse(Vec2(10f, Float.POSITIVE_INFINITY))
        assertEquals(prevVel, body60.velocity)
    }
}