package com.avik.engine.fx

import com.avik.engine.core.math.Vec3
import com.avik.engine.core.pool.ObjectPool
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshotBuilder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

data class ParticleSpec(
    val position: Vec3,
    val velocity: Vec3 = Vec3.ZERO,
    val gravity: Vec3 = Vec3.ZERO,
    val sizeStart: Float = 5f,
    val sizeEnd: Float = 0f,
    val colorArgb: Int = RenderCommand.WHITE_ARGB,
    val alphaStart: Float = 1f,
    val alphaEnd: Float = 0f,
    val lifetimeSeconds: Float = 0.45f,
    val drag: Float = 0f,
    val layer: Int = 10
)

internal class Particle2D(
    var id: Long = 0L,
    var position: Vec3 = Vec3.ZERO,
    var velocity: Vec3 = Vec3.ZERO,
    var gravity: Vec3 = Vec3.ZERO,
    var sizeStart: Float = 5f,
    var sizeEnd: Float = 0f,
    var colorArgb: Int = RenderCommand.WHITE_ARGB,
    var alphaStart: Float = 1f,
    var alphaEnd: Float = 0f,
    var lifetime: Float = 0.45f,
    var age: Float = 0f,
    var drag: Float = 0f,
    var layer: Int = 10
) {
    fun reset() {
        id = 0L
        position = Vec3.ZERO
        velocity = Vec3.ZERO
        gravity = Vec3.ZERO
        sizeStart = 5f
        sizeEnd = 0f
        colorArgb = RenderCommand.WHITE_ARGB
        alphaStart = 1f
        alphaEnd = 0f
        lifetime = 0.45f
        age = 0f
        drag = 0f
        layer = 10
    }
}

/**
 * Pooled particle emitter supporting both 2D (x, y) and 2.5D height (z) trajectories.
 * Reuses internal Particle2D instances via ObjectPool to reduce GC churn on Android.
 */
class ParticleSystem2D(
    val maxParticles: Int = 512,
    private val random: Random = Random.Default
) {
    private val pool = ObjectPool(
        factory = { Particle2D() },
        reset = { it.reset() },
        maxCapacity = maxParticles
    )
    private val active = ArrayList<Particle2D>(minOf(maxParticles, 64))
    private var nextId: Long = 0L

    val activeCount: Int get() = active.size
    val poolCreatedCount: Int get() = pool.totalCreated

    init {
        require(maxParticles >= 1) { "maxParticles must be >= 1, got $maxParticles" }
    }

    fun spawn(spec: ParticleSpec): Boolean {
        if (active.size >= maxParticles) return false
        if (!spec.lifetimeSeconds.isFinite() || spec.lifetimeSeconds <= 0f) return false

        val p = pool.acquire()
        p.id = nextId++
        p.position = spec.position
        p.velocity = spec.velocity
        p.gravity = spec.gravity
        p.sizeStart = spec.sizeStart.coerceAtLeast(0f)
        p.sizeEnd = spec.sizeEnd.coerceAtLeast(0f)
        p.colorArgb = spec.colorArgb
        p.alphaStart = spec.alphaStart.coerceIn(0f, 1f)
        p.alphaEnd = spec.alphaEnd.coerceIn(0f, 1f)
        p.lifetime = spec.lifetimeSeconds
        p.age = 0f
        p.drag = spec.drag.coerceAtLeast(0f)
        p.layer = spec.layer
        active.add(p)
        return true
    }

    fun emitBurst(
        origin: Vec3,
        count: Int,
        speedMin: Float = 40f,
        speedMax: Float = 160f,
        colorArgb: Int = RenderCommand.WHITE_ARGB,
        gravity: Vec3 = Vec3(0f, 220f, 0f),
        sizeStart: Float = 5f,
        sizeEnd: Float = 0f,
        lifetimeMin: Float = 0.25f,
        lifetimeMax: Float = 0.55f,
        drag: Float = 1.5f,
        layer: Int = 10
    ): Int {
        if (count <= 0) return 0
        val loSpeed = minOf(speedMin, speedMax)
        val hiSpeed = maxOf(speedMin, speedMax)
        val loLife = minOf(lifetimeMin, lifetimeMax).coerceAtLeast(0.01f)
        val hiLife = maxOf(lifetimeMin, lifetimeMax).coerceAtLeast(loLife)

        var spawned = 0
        repeat(count) {
            val angle = random.nextDouble(0.0, PI * 2.0)
            val speed = loSpeed + random.nextFloat() * (hiSpeed - loSpeed)
            val life = loLife + random.nextFloat() * (hiLife - loLife)
            val ok = spawn(
                ParticleSpec(
                    position = origin,
                    velocity = Vec3(
                        x = (cos(angle) * speed).toFloat(),
                        y = (sin(angle) * speed).toFloat(),
                        z = 0f
                    ),
                    gravity = gravity,
                    sizeStart = sizeStart,
                    sizeEnd = sizeEnd,
                    colorArgb = colorArgb,
                    alphaStart = 1f,
                    alphaEnd = 0f,
                    lifetimeSeconds = life,
                    drag = drag,
                    layer = layer
                )
            )
            if (ok) spawned++
        }
        return spawned
    }

    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f || active.isEmpty()) return

        for (i in active.lastIndex downTo 0) {
            val p = active[i]
            p.age += deltaSeconds
            if (p.age >= p.lifetime) {
                pool.release(p)
                val last = active.lastIndex
                if (i != last) active[i] = active[last]
                active.removeAt(last)
                continue
            }

            p.velocity = p.velocity + p.gravity * deltaSeconds
            if (p.drag > 0f) {
                val factor = (1f - p.drag * deltaSeconds).coerceIn(0f, 1f)
                p.velocity = p.velocity * factor
            }
            p.position = p.position + p.velocity * deltaSeconds
        }
    }

    fun emitRenderCommands(builder: RenderSnapshotBuilder) {
        for (p in active) {
            val t = (p.age / p.lifetime).coerceIn(0f, 1f)
            val size = p.sizeStart + (p.sizeEnd - p.sizeStart) * t
            val alpha = p.alphaStart + (p.alphaEnd - p.alphaStart) * t
            if (size <= 0.05f || alpha <= 0.004f) continue

            builder.add(
                RenderCommand.Circle(
                    position = p.position,
                    radius = size,
                    colorArgb = applyAlpha(p.colorArgb, alpha),
                    filled = true,
                    layer = p.layer,
                    sortY = p.position.y,
                    tieBreaker = p.id
                )
            )
        }
    }

    fun clear() {
        for (p in active) {
            pool.release(p)
        }
        active.clear()
    }
}