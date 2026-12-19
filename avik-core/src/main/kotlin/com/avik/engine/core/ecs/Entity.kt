package com.avik.engine.core.ecs

/**
 * Generational entity handle packed into a 64-bit value (zero boxing on hot paths).
 * Upper 32 bits = slot index, lower 32 bits = generation counter.
 */
@JvmInline
value class EntityId(val packed: Long) {
    val index: Int get() = (packed ushr 32).toInt()
    val generation: Int get() = packed.toInt()
    val isNone: Boolean get() = packed == NONE.packed

    override fun toString(): String =
        if (isNone) "EntityId(NONE)" else "EntityId(idx=$index, gen=$generation)"

    companion object {
        val NONE = EntityId(-1L)

        fun of(index: Int, generation: Int): EntityId {
            require(index >= 0) { "Entity index must be >= 0, got $index" }
            require(generation >= 0) { "Entity generation must be >= 0, got $generation" }
            val packed = (index.toLong() shl 32) or (generation.toLong() and 0xFFFF_FFFFL)
            return EntityId(packed)
        }
    }
}

/**
 * Marker interface for pure data components attached to entities.
 */
interface Component