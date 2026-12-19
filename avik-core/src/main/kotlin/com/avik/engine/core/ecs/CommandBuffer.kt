package com.avik.engine.core.ecs

import kotlin.reflect.KClass

/**
 * Queues structural entity/component mutations to run safely at sync points
 * instead of mutating collections mid-iteration.
 */
class CommandBuffer {
    private val pending = mutableListOf<(World) -> Unit>()

    val pendingCount: Int get() = pending.size

    fun spawn(vararg components: Component, onCreated: ((EntityId) -> Unit)? = null) {
        val snapshot = components.copyOf()
        pending.add { world ->
            val id = world.createEntity()
            for (component in snapshot) {
                world.set(id, component)
            }
            onCreated?.invoke(id)
        }
    }

    fun destroy(entity: EntityId) {
        pending.add { world ->
            world.destroyEntity(entity)
        }
    }

    fun set(entity: EntityId, component: Component) {
        pending.add { world ->
            world.set(entity, component)
        }
    }

    fun remove(entity: EntityId, type: KClass<out Component>) {
        pending.add { world ->
            world.remove(entity, type)
        }
    }

    inline fun <reified T : Component> remove(entity: EntityId) {
        remove(entity, T::class)
    }

    fun run(action: (World) -> Unit) {
        pending.add(action)
    }

    internal fun flush(world: World) {
        if (pending.isEmpty()) return
        val batch = pending.toList()
        pending.clear()
        for (command in batch) {
            command(world)
        }
    }

    internal fun clear() {
        pending.clear()
    }
}