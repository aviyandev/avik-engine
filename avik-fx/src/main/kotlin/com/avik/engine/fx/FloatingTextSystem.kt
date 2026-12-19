package com.avik.engine.fx

import com.avik.engine.core.math.Vec3
import com.avik.engine.core.pool.ObjectPool
import com.avik.engine.core.ports.RenderCommand
import com.avik.engine.core.ports.RenderSnapshotBuilder

data class FloatingTextSpec(
    val text: String,
    val position: Vec3,
    val velocity: Vec3 = Vec3(0f, -55f, 0f),
    val sizeWorld: Float = 18f,
    val colorArgb: Int = RenderCommand.WHITE_ARGB,
    val alphaStart: Float = 1f,
    val alphaEnd: Float = 0f,
    val lifetimeSeconds: Float = 0.65f,
    val layer: Int = 120
)

internal class FloatingTextItem(
    var id: Long = 0L,
    var text: String = "",
    var position: Vec3 = Vec3.ZERO,
    var velocity: Vec3 = Vec3.ZERO,
    var sizeWorld: Float = 18f,
    var colorArgb: Int = RenderCommand.WHITE_ARGB,
    var alphaStart: Float = 1f,
    var alphaEnd: Float = 0f,
    var lifetime: Float = 0.65f,
    var age: Float = 0f,
    var layer: Int = 120
) {
    fun reset() {
        id = 0L
        text = ""
        position = Vec3.ZERO
        velocity = Vec3.ZERO
        sizeWorld = 18f
        colorArgb = RenderCommand.WHITE_ARGB
        alphaStart = 1f
        alphaEnd = 0f
        lifetime = 0.65f
        age = 0f
        layer = 120
    }
}

/**
 * Pooled floating combat/score text popups (e.g. "+10", "CRIT!") emitted as RenderCommand.Text.
 * Rejects non-finite vectors and sanitizes size/alpha values against NaN propagation.
 */
class FloatingTextSystem(val maxItems: Int = 64) {
    private val pool = ObjectPool(
        factory = { FloatingTextItem() },
        reset = { it.reset() },
        maxCapacity = maxItems
    )
    private val active = ArrayList<FloatingTextItem>(minOf(maxItems, 16))
    private var nextId: Long = 0L

    val activeCount: Int get() = active.size
    val poolCreatedCount: Int get() = pool.totalCreated

    init {
        require(maxItems >= 1) { "maxItems must be >= 1, got $maxItems" }
    }

    fun spawn(spec: FloatingTextSpec): Boolean {
        if (active.size >= maxItems) return false
        if (spec.text.isEmpty() || !spec.lifetimeSeconds.isFinite() || spec.lifetimeSeconds <= 0f) {
            return false
        }
        if (!spec.position.isFiniteVec() || !spec.velocity.isFiniteVec()) {
            return false
        }

        val item = pool.acquire()
        item.id = nextId++
        item.text = spec.text
        item.position = spec.position
        item.velocity = spec.velocity
        item.sizeWorld = finiteAtLeast(spec.sizeWorld, 1f, 18f)
        item.colorArgb = spec.colorArgb
        item.alphaStart = finiteIn(spec.alphaStart, 0f, 1f, 0f)
        item.alphaEnd = finiteIn(spec.alphaEnd, 0f, 1f, 0f)
        item.lifetime = spec.lifetimeSeconds
        item.age = 0f
        item.layer = spec.layer
        active.add(item)
        return true
    }

    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f || active.isEmpty()) return

        for (i in active.lastIndex downTo 0) {
            val item = active[i]
            item.age += deltaSeconds
            if (item.age >= item.lifetime) {
                pool.release(item)
                val last = active.lastIndex
                if (i != last) active[i] = active[last]
                active.removeAt(last)
                continue
            }
            item.position = item.position + item.velocity * deltaSeconds
        }
    }

    fun emitRenderCommands(builder: RenderSnapshotBuilder) {
        for (item in active) {
            val t = (item.age / item.lifetime).coerceIn(0f, 1f)
            val alpha = item.alphaStart + (item.alphaEnd - item.alphaStart) * t
            if (!alpha.isFinite() || alpha <= 0.004f) continue

            builder.add(
                RenderCommand.Text(
                    text = item.text,
                    position = item.position,
                    sizeWorld = item.sizeWorld,
                    colorArgb = applyAlpha(item.colorArgb, alpha),
                    layer = item.layer,
                    sortY = item.position.y,
                    tieBreaker = item.id
                )
            )
        }
    }

    fun clear() {
        for (item in active) {
            pool.release(item)
        }
        active.clear()
    }
}