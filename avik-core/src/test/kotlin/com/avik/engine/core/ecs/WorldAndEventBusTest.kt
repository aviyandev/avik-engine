package com.avik.engine.core.ecs

import com.avik.engine.core.EngineLoop
import com.avik.engine.core.event.EventSubscription
import com.avik.engine.core.event.GameEvent
import com.avik.engine.core.math.Vec3
import com.avik.engine.core.time.GameClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldAndEventBusTest {
    private data class Position(val value: Vec3) : Component
    private data class Velocity(val value: Vec3) : Component
    private data class Tag(val name: String) : Component
    private data class ScoreEvent(val points: Int) : GameEvent

    @Test
    fun recyclesSlotsWithGenerationalSafety() {
        val world = World()
        val first = world.spawn(Position(Vec3(1f, 2f, 0f)))
        assertTrue(world.isAlive(first))
        assertTrue(world.destroyEntity(first))
        assertFalse(world.destroyEntity(first))
        assertFalse(world.isAlive(first))
        assertFalse(world.set(first, Tag("stale")))
        assertNull(world.get<Position>(first))

        val second = world.spawn(Position(Vec3(9f, 9f, 3f)))
        assertEquals(first.index, second.index)
        assertNotEquals(first.generation, second.generation)
        assertFalse(world.isAlive(first))
        assertTrue(world.isAlive(second))
        assertEquals(Vec3(9f, 9f, 3f), world.get<Position>(second)?.value)
        assertEquals(1, world.aliveCount)
    }

    @Test
    fun deferredCommandsMutateSafelyDuringThousandEntityIteration() {
        val world = World()
        repeat(1_000) { i ->
            world.spawn(Position(Vec3(i.toFloat(), 0f, 0f)), Tag(if (i % 2 == 0) "even" else "odd"))
        }

        val spawned = mutableListOf<EntityId>()
        world.addSystem(priority = 0) { ctx, _ ->
            ctx.world.forEach<Position, Tag> { id, _, tag ->
                if (tag.name == "even") {
                    ctx.commands.destroy(id)
                } else {
                    ctx.commands.remove<Tag>(id)
                    ctx.commands.spawn(Tag("fresh")) { created -> spawned.add(created) }
                }
            }
        }

        world.step(0.016f)
        assertEquals(1_000, world.aliveCount)
        assertEquals(500, spawned.size)
        assertEquals(500, world.entitiesWith(Tag::class).size)
        assertTrue(spawned.all { world.isAlive(it) })
    }

    @Test
    fun systemsExecuteInPriorityOrderAndDeliverEventsSafely() {
        val world = World()
        val order = mutableListOf<String>()
        var totalScore = 0
        var sub: EventSubscription? = null

        sub = world.events.subscribe<ScoreEvent> { event ->
            totalScore += event.points
            if (totalScore >= 10) sub?.cancel()
        }

        world.addSystem(priority = 20) { _, _ -> order.add("physics") }
        world.addSystem(priority = -10) { ctx, _ ->
            order.add("input")
            ctx.events.emit(ScoreEvent(10))
            ctx.events.emit(ScoreEvent(5))
        }
        world.addSystem(priority = 0) { _, _ -> order.add("gameplay") }

        world.step(0.016f)
        assertEquals(listOf("input", "gameplay", "physics"), order)
        assertEquals(10, totalScore)

        world.events.emit(ScoreEvent(50))
        world.events.dispatch()
        assertEquals(10, totalScore)
    }

    @Test
    fun integratesCleanlyWithEngineLoopForThousandTicks() {
        val world = World()
        val runner = world.spawn(
            Position(Vec3.ZERO),
            Velocity(Vec3(10f, 0f, 2f))
        )
        world.addSystem { ctx, dt ->
            ctx.world.forEach<Position, Velocity> { id, pos, vel ->
                ctx.world.set(id, Position(pos.value + vel.value * dt))
            }
        }

        val loop = EngineLoop(
            clock = GameClock(fixedStepSeconds = 0.01f),
            onFixedUpdate = { dt -> world.step(dt) }
        )
        repeat(1_000) { loop.stepFrame(0.01f) }

        val finalPos = world.get<Position>(runner)?.value ?: error("missing position")
        assertEquals(100f, finalPos.x, 1e-2f)
        assertEquals(0f, finalPos.y, 1e-4f)
        assertEquals(20f, finalPos.z, 1e-2f)
    }
}