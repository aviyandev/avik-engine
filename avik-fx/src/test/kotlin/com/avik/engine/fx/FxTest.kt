package com.avik.engine.fx

import com.avik.engine.core.math.Rect
import com.avik.engine.core.math.Vec2
import com.avik.engine.core.math.Vec3
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshotBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FxTest {
    private val tol = 1e-3f

    @Test
    fun cameraFollowsClampsBoundsAndDecaysShakeToZero() {
        val cam = Camera2D(
            viewportWidth = 200f,
            viewportHeight = 100f,
            initialPosition = Vec2(100f, 50f),
            bounds = Rect(0f, 0f, 500f, 300f),
            shakeDecay = 2f
        )

        cam.follow(Vec2(1000f, 1000f), deltaSeconds = 0.5f, smoothing = 0f)
        assertEquals(400f, cam.position.x, tol)
        assertEquals(250f, cam.position.y, tol)

        // When viewport is wider than world bounds, camera centers inside bounds.
        cam.bounds = Rect(10f, 20f, 100f, 60f)
        cam.snapTo(Vec2(0f, 0f))
        assertEquals(60f, cam.position.x, tol)
        assertEquals(50f, cam.position.y, tol)

        cam.addShake(0.6f)
        cam.update(0.1f)
        assertTrue(cam.trauma > 0f)
        assertTrue(cam.toSnapshot().position != cam.position || cam.shakeAngle != 0f)

        cam.update(1.0f)
        assertEquals(0f, cam.trauma, tol)
        assertEquals(Vec2.ZERO, cam.shakeOffset)
        assertEquals(0f, cam.shakeAngle, tol)
    }

    @Test
    fun hitStopMergesMaxDurationFreezesAndResumesCleanly() {
        val hitStop = HitStop()
        assertFalse(hitStop.isActive)

        hitStop.trigger(0.05f)
        hitStop.trigger(0.02f) // shorter call must not shorten existing freeze
        assertEquals(0.05f, hitStop.remainingSeconds, tol)

        assertTrue(hitStop.update(0.02f))
        assertTrue(hitStop.update(0.02f))
        assertFalse(hitStop.update(0.02f))
        assertFalse(hitStop.isActive)

        hitStop.trigger(0.1f)
        hitStop.reset()
        assertFalse(hitStop.isActive)
    }

    @Test
    fun particleSystemReusesPoolRespectsCapAndEmitsCommands() {
        val particles = ParticleSystem2D(maxParticles = 10, random = Random(42))
        val firstSpawned = particles.emitBurst(
            origin = Vec3(50f, 50f, 10f),
            count = 12,
            colorArgb = 0xFFFFD54F.toInt(),
            lifetimeMin = 0.4f,
            lifetimeMax = 0.4f
        )
        assertEquals(10, firstSpawned)
        assertEquals(10, particles.activeCount)
        assertEquals(10, particles.poolCreatedCount)

        particles.update(0.2f)
        val builder = RenderSnapshotBuilder()
        particles.emitRenderCommands(builder)
        val cmds = builder.build(1L, 0.2, 0f).commands
        assertEquals(10, cmds.size)
        val sample = cmds.first() as RenderCommand.Circle
        val alpha = (sample.colorArgb ushr 24) and 0xFF
        assertTrue(alpha in 120..135)
        assertEquals(10f, sample.position.z, tol)

        // Expire all, then burst again -> pool must reuse without new allocations.
        particles.update(0.3f)
        assertEquals(0, particles.activeCount)

        particles.emitBurst(origin = Vec3.ZERO, count = 8, lifetimeMin = 0.5f, lifetimeMax = 0.5f)
        assertEquals(8, particles.activeCount)
        assertEquals(10, particles.poolCreatedCount)

        particles.clear()
        assertEquals(0, particles.activeCount)
    }

    @Test
    fun floatingTextRisesFadesAndReusesPool() {
        val texts = FloatingTextSystem(maxItems = 4)
        assertTrue(
            texts.spawn(
                FloatingTextSpec(
                    text = "+10",
                    position = Vec3(100f, 100f, 0f),
                    velocity = Vec3(0f, -60f, 0f),
                    colorArgb = 0xFFFFD54F.toInt(),
                    lifetimeSeconds = 0.5f
                )
            )
        )

        texts.update(0.25f)
        val builder = RenderSnapshotBuilder()
        texts.emitRenderCommands(builder)
        val cmd = builder.build(2L, 0.25, 0f).commands.single() as RenderCommand.Text
        assertEquals("+10", cmd.text)
        assertEquals(85f, cmd.position.y, tol)
        val alpha = (cmd.colorArgb ushr 24) and 0xFF
        assertTrue(alpha in 120..135)

        texts.update(0.3f)
        assertEquals(0, texts.activeCount)

        assertTrue(texts.spawn(FloatingTextSpec(text = "CRIT", position = Vec3.ZERO)))
        assertEquals(1, texts.poolCreatedCount)
    }
}